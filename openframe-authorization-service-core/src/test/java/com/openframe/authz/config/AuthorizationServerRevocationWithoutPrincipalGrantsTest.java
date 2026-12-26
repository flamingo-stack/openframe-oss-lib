package com.openframe.authz.config;

import com.openframe.authz.config.tenant.TenantContextFilter;
import com.openframe.authz.security.AuthAudit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@DirtiesContext
@SpringJUnitWebConfig(AuthorizationServerRevocationWithoutPrincipalGrantsTest.Wiring.class)
class AuthorizationServerRevocationWithoutPrincipalGrantsTest {

    private static final String REVOKE = "/acme/oauth2/revoke";
    private static final String CLIENT_ID = "openframe-gateway";
    private static final String CLIENT_SECRET = "gateway-secret";
    private static final String REFRESH_TOKEN = "refresh-token-value";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private RegisteredClientRepository registeredClientRepository;
    @Autowired
    private OAuth2AuthorizationService authorizationService;
    @Autowired
    private AuthAudit authAudit;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private final ArgumentCaptor<OAuth2Authorization> savedSessionCaptor = ArgumentCaptor.forClass(OAuth2Authorization.class);
    private MockMvc mvc;
    private RegisteredClient gatewayClient;
    private OAuth2Authorization staffSession;

    @BeforeEach
    void setUp() {
        clearInvocations(authorizationService, authAudit);
        String storedSecret = passwordEncoder.encode(CLIENT_SECRET);
        gatewayClient = RegisteredClient.withId("rc-gateway")
                .clientId(CLIENT_ID)
                .clientSecret(storedSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .redirectUri("https://shared.example/oauth/callback")
                .build();
        Instant issuedAt = Instant.now();
        Instant expiresAt = issuedAt.plusSeconds(604800);
        OAuth2RefreshToken refreshToken = new OAuth2RefreshToken(REFRESH_TOKEN, issuedAt, expiresAt);
        staffSession = OAuth2Authorization.withRegisteredClient(gatewayClient)
                .id("session-1")
                .principalName("ada@acme.com")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .refreshToken(refreshToken)
                .build();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new TenantContextFilter())
                .apply(springSecurity())
                .build();
    }

    @Test
    void revoke_noPrincipalGrantInTheApplication_tokenLookedUpOnlyOnceByTheRevocationItself() throws Exception {
        // setup
        when(registeredClientRepository.findByClientId(CLIENT_ID)).thenReturn(gatewayClient);
        when(authorizationService.findByToken(REFRESH_TOKEN, null)).thenReturn(staffSession);

        // execution
        mvc.perform(post(REVOKE).with(httpBasic(CLIENT_ID, CLIENT_SECRET))
                .param("token", REFRESH_TOKEN)
                .param("token_type_hint", "refresh_token")).andReturn();

        // verifications
        verify(authorizationService).findByToken(REFRESH_TOKEN, null);
    }

    @Test
    void revoke_noPrincipalGrantInTheApplication_staffRefreshTokenStillInvalidated() throws Exception {
        // setup
        when(registeredClientRepository.findByClientId(CLIENT_ID)).thenReturn(gatewayClient);
        when(authorizationService.findByToken(REFRESH_TOKEN, null)).thenReturn(staffSession);

        // execution
        MvcResult result = mvc.perform(post(REVOKE).with(httpBasic(CLIENT_ID, CLIENT_SECRET))
                .param("token", REFRESH_TOKEN)
                .param("token_type_hint", "refresh_token")).andReturn();

        // verifications
        assertThat(result.getResponse().getStatus()).isEqualTo(HttpStatus.OK.value());
        verify(authorizationService).save(savedSessionCaptor.capture());
        assertThat(savedSessionCaptor.getValue().getRefreshToken().isInvalidated()).isTrue();
    }

    @Configuration
    @Import(AuthorizationServerSessionTest.Wiring.class)
    static class Wiring {
    }
}
