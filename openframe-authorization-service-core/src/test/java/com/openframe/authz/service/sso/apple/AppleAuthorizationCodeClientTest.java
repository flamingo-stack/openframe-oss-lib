package com.openframe.authz.service.sso.apple;

import com.openframe.authz.config.oidc.AppleSSOProperties;
import com.openframe.authz.service.auth.strategy.AppleClientSecrets;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.data.document.sso.SSOConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.Optional;

import static com.openframe.authz.support.TestTokens.idToken;
import static com.openframe.authz.support.TestTokens.rsaKeyPair;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AppleAuthorizationCodeClientTest {

    private static final String TOKEN_URL = "https://appleid.apple.com/auth/token";

    private final SSOConfigService ssoConfigService = mock(SSOConfigService.class);
    private final AppleClientSecrets clientSecrets = mock(AppleClientSecrets.class);
    private MockRestServiceServer apple;
    private AppleAuthorizationCodeClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        apple = MockRestServiceServer.bindTo(builder).build();
        client = new AppleAuthorizationCodeClient(new AppleSSOProperties(), ssoConfigService, clientSecrets, builder);
        SSOConfig cfg = new SSOConfig();
        cfg.setTeamId("TEAM");
        cfg.setKeyId("KEY");
        when(ssoConfigService.getEffectiveSSOConfig("tenant-1", "apple")).thenReturn(Optional.of(cfg));
        when(clientSecrets.clientSecret(eq(cfg), anyString())).thenReturn("client-secret-jwt");
    }

    private static String tokenResponse(String subject) {
        String idToken = idToken(rsaKeyPair(), "https://appleid.apple.com", "com.openframe.app", subject, Map.of());
        return "{\"id_token\":\"" + idToken + "\",\"refresh_token\":\"apple-refresh\"}";
    }

    @Test
    void shouldRedeemCodeForTheBundleAndReturnRefreshToken() {
        apple.expect(requestTo(TOKEN_URL)).andExpect(method(HttpMethod.POST))
                .andExpect(content().formDataContains(Map.of(
                        "grant_type", "authorization_code", "code", "code-1",
                        "client_id", "com.openframe.app", "client_secret", "client-secret-jwt")))
                .andRespond(withSuccess(tokenResponse("apple-sub"), MediaType.APPLICATION_JSON));

        assertThat(client.redeemAndVerify("com.openframe.app", "code-1", "apple-sub", "tenant-1")).isEqualTo("apple-refresh");
        apple.verify();
    }

    // CU-17tkuw6g459 criterion 17: the native exchange asks for the secret of the bundle id, never of the web client
    @Test
    void shouldAskForTheClientSecretOfTheBundleId() {
        apple.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(tokenResponse("apple-sub"), MediaType.APPLICATION_JSON));

        client.redeemAndVerify("com.openframe.app", "code-1", "apple-sub", "tenant-1");

        verify(clientSecrets).clientSecret(any(SSOConfig.class), eq("com.openframe.app"));
        verify(ssoConfigService, never()).getDecryptedClientSecret(any());
    }

    // Review CU-17tkuw6g459 #2: a KMS outage is an OAuth server_error, not an unhandled 500
    @Test
    void aClientSecretFailureIsAnOAuthServerError() {
        when(clientSecrets.clientSecret(any(SSOConfig.class), eq("com.openframe.app")))
                .thenThrow(new IllegalStateException("Cloud KMS could not sign"));

        assertThatThrownBy(() -> client.redeemAndVerify("com.openframe.app", "code-1", "apple-sub", "tenant-1"))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class, e -> {
                    assertThat(e.getError().getErrorCode()).isEqualTo("server_error");
                    assertThat(e.getError().getDescription()).contains("temporarily unavailable");
                });
        apple.verify();
    }

    // Review CU-17tkuw6g459 r2 #5: a tenant key without teamId/keyId is a config error, not an outage
    @Test
    void aMisconfiguredAppleKeyIsAnInvalidClient() {
        when(clientSecrets.clientSecret(any(SSOConfig.class), eq("com.openframe.app")))
                .thenThrow(new IllegalArgumentException("Apple SSO config needs teamId and keyId"));

        assertThatThrownBy(() -> client.redeemAndVerify("com.openframe.app", "code-1", "apple-sub", "tenant-1"))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class, e -> {
                    assertThat(e.getError().getErrorCode()).isEqualTo("invalid_client");
                    assertThat(e.getError().getDescription()).contains("misconfigured");
                });
        apple.verify();
    }

    @Test
    void shouldRejectCodeThatBelongsToAnotherAppleUser() {
        apple.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(tokenResponse("someone-else"), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.redeemAndVerify("com.openframe.app", "stolen-code", "apple-sub", "tenant-1"))
                .isInstanceOf(OAuth2AuthenticationException.class)
                .hasMessageContaining("does not belong to the presented identity token");
    }

    @Test
    void shouldRejectWhenAppleRefusesTheCode() {
        apple.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.BAD_REQUEST).body("{\"error\":\"invalid_grant\"}")
                .contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.redeemAndVerify("com.openframe.app", "code", "apple-sub", "tenant-1"))
                .hasMessageContaining("Apple rejected the authorization code");
    }

    @Test
    void shouldRejectResponseWithoutOrWithBrokenIdToken() {
        apple.expect(requestTo(TOKEN_URL)).andRespond(withSuccess("{\"refresh_token\":\"r\"}", MediaType.APPLICATION_JSON));
        apple.expect(requestTo(TOKEN_URL)).andRespond(withSuccess("{\"id_token\":\"not-a-jwt\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.redeemAndVerify("com.openframe.app", "c", "apple-sub", "tenant-1"))
                .hasMessageContaining("returned no id_token");
        assertThatThrownBy(() -> client.redeemAndVerify("com.openframe.app", "c", "apple-sub", "tenant-1"))
                .hasMessageContaining("unparseable id_token");
    }

    @Test
    void shouldRefuseTenantWithoutAppleConfig() {
        when(ssoConfigService.getEffectiveSSOConfig("tenant-2", "apple")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> client.redeemAndVerify("com.openframe.app", "c", "apple-sub", "tenant-2"))
                .hasMessageContaining("not configured for this tenant");
    }
}
