package com.openframe.authz.config;

import com.openframe.authz.config.tenant.TenantContextFilter;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.security.AuthAudit.EndingSession;
import com.openframe.authz.security.grant.PrincipalGrant;
import com.openframe.data.document.auth.AuthUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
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
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@DirtiesContext
@SpringJUnitWebConfig(AuthorizationServerRevocationWiringTest.Wiring.class)
class AuthorizationServerRevocationWiringTest {

    private static final String REVOKE = "/acme/oauth2/revoke";
    private static final String CLIENT_ID = "openframe-gateway";
    private static final String CLIENT_SECRET = "gateway-secret";
    private static final String REFRESH_TOKEN = "refresh-token-value";
    private static final AuthorizationGrantType CLIENT_ACCOUNT_GRANT =
            new AuthorizationGrantType("urn:openframe:params:oauth:grant-type:client-account");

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
                .authorizationGrantType(CLIENT_ACCOUNT_GRANT)
                .redirectUri("https://shared.example/oauth/callback")
                .build();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new TenantContextFilter())
                .apply(springSecurity())
                .build();
    }

    @Test
    void revoke_refreshTokenOfAClientAccountSession_sessionLeftUntouched() throws Exception {
        // setup
        OAuth2Authorization personSession = sessionBegunWith(CLIENT_ACCOUNT_GRANT);
        when(registeredClientRepository.findByClientId(CLIENT_ID)).thenReturn(gatewayClient);
        when(authorizationService.findByToken(REFRESH_TOKEN, null)).thenReturn(personSession);

        // execution
        MvcResult result = mvc.perform(post(REVOKE).with(httpBasic(CLIENT_ID, CLIENT_SECRET))
                .param("token", REFRESH_TOKEN)).andReturn();

        // verifications
        assertThat(result.getResponse().getStatus()).isEqualTo(HttpStatus.OK.value());
        verify(authorizationService, never()).save(any(OAuth2Authorization.class));
    }

    @Test
    void revoke_refreshTokenOfAStaffSession_refreshTokenInvalidated() throws Exception {
        // setup
        OAuth2Authorization staffSession = sessionBegunWith(AuthorizationGrantType.AUTHORIZATION_CODE);
        when(registeredClientRepository.findByClientId(CLIENT_ID)).thenReturn(gatewayClient);
        when(authorizationService.findByToken(REFRESH_TOKEN, null)).thenReturn(staffSession);

        // execution
        MvcResult result = mvc.perform(post(REVOKE).with(httpBasic(CLIENT_ID, CLIENT_SECRET))
                .param("token", REFRESH_TOKEN)).andReturn();

        // verifications
        assertThat(result.getResponse().getStatus()).isEqualTo(HttpStatus.OK.value());
        verify(authorizationService).save(savedSessionCaptor.capture());
        assertThat(savedSessionCaptor.getValue().getRefreshToken().isInvalidated()).isTrue();
    }

    @Test
    void revoke_refreshTokenOfAStaffSession_logoutAudited() throws Exception {
        // setup
        OAuth2Authorization staffSession = sessionBegunWith(AuthorizationGrantType.AUTHORIZATION_CODE);
        AuthUser staff = AuthUser.builder().email("ada@acme.com").build();
        EndingSession ending = new EndingSession(staff, "session-1");
        when(registeredClientRepository.findByClientId(CLIENT_ID)).thenReturn(gatewayClient);
        when(authorizationService.findByToken(REFRESH_TOKEN, null)).thenReturn(staffSession);
        when(authAudit.sessionEndedBy(REFRESH_TOKEN)).thenReturn(Optional.of(ending));

        // execution
        mvc.perform(post(REVOKE).with(httpBasic(CLIENT_ID, CLIENT_SECRET))
                .param("token", REFRESH_TOKEN)).andReturn();

        // verifications
        verify(authAudit).recordLogout(ending);
    }

    private OAuth2Authorization sessionBegunWith(AuthorizationGrantType grantType) {
        Instant issuedAt = Instant.now();
        Instant expiresAt = issuedAt.plusSeconds(604800);
        OAuth2RefreshToken refreshToken = new OAuth2RefreshToken(REFRESH_TOKEN, issuedAt, expiresAt);
        return OAuth2Authorization.withRegisteredClient(gatewayClient)
                .id("session-1")
                .principalName("principal-1")
                .authorizationGrantType(grantType)
                .refreshToken(refreshToken)
                .build();
    }

    @Configuration
    @Import(AuthorizationServerSessionTest.Wiring.class)
    static class Wiring {

        @Bean
        PrincipalGrant clientAccountGrant() {
            return new ClientAccountGrantStub();
        }
    }

    private static final class ClientAccountGrantStub implements PrincipalGrant {

        @Override
        public boolean owns(AuthorizationGrantType grantType) {
            return CLIENT_ACCOUNT_GRANT.equals(grantType);
        }

        @Override
        public void customize(JwtEncodingContext context, String tenantId) {
        }
    }
}
