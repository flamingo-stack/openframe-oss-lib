package com.openframe.authz.config;

import com.nimbusds.jose.jwk.RSAKey;
import com.openframe.authz.config.tenant.TenantContextFilter;
import com.openframe.authz.keys.TenantKeyService;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.service.auth.strategy.SsoProviderRegistry;
import com.openframe.authz.service.ratelimit.LoginAttemptLimiter;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.authz.service.sso.SignupTicketService;
import com.openframe.authz.service.sso.SsoIdentityService;
import com.openframe.authz.service.sso.SsoOidcUserService;
import com.openframe.authz.service.sso.apple.AppleAuthorizationCodeClient;
import com.openframe.authz.service.sso.apple.AppleNativeTokenVerifier;
import com.openframe.authz.service.sso.apple.AppleTokenService;
import com.openframe.authz.service.tenant.TenantService;
import com.openframe.authz.service.user.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The production {@link AuthorizationServerConfig#authorizationServerSecurityFilterChain} behind the tenant filter:
 * the public documents and the token endpoint answer without a session, for any tenant id. Guards that nothing in
 * the chain (request cache, CSRF, security context) creates one where the tenant filter no longer does.
 */
@SpringJUnitWebConfig(AuthorizationServerSessionTest.Wiring.class)
class AuthorizationServerSessionTest {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private TenantKeyService tenantKeyService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        RSAKey key = new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                .privateKey((RSAPrivateKey) pair.getPrivate()).keyID("kid-test").build();
        when(tenantKeyService.getOrCreateActiveKey(anyString())).thenReturn(key);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new TenantContextFilter())
                .apply(springSecurity())
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/acme/oauth2/jwks", "/acme/.well-known/openid-configuration"})
    @DisplayName("Given a public document of a tenant, when it is fetched, then it is served without a session")
    void publicDocument_servedWithoutSession(String path) throws Exception {
        MvcResult result = mvc.perform(get(path)).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getRequest().getSession(false)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/acme/oauth2/token", "/made-up/oauth2/token"})
    @DisplayName("Given a token request without client credentials, when it is refused, then no session is created")
    void tokenRequest_createsNoSession(String path) throws Exception {
        MvcResult result = mvc.perform(post(path).accept(MediaType.APPLICATION_JSON)
                .param("grant_type", "client_credentials")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        assertThat(result.getRequest().getSession(false)).isNull();
    }

    @Configuration
    @EnableWebMvc
    @Import(AuthorizationServerConfig.class)
    static class Wiring {

        @Bean TenantKeyService tenantKeyService() { return mock(TenantKeyService.class); }
        @Bean RegisteredClientRepository registeredClientRepository() { return mock(RegisteredClientRepository.class); }
        @Bean OAuth2AuthorizationService authorizationService() { return mock(OAuth2AuthorizationService.class); }
        @Bean SsoProviderRegistry ssoProviderRegistry() { return mock(SsoProviderRegistry.class); }
        @Bean AppleNativeTokenVerifier appleNativeTokenVerifier() { return mock(AppleNativeTokenVerifier.class); }
        @Bean AppleAuthorizationCodeClient appleAuthorizationCodeClient() { return mock(AppleAuthorizationCodeClient.class); }
        @Bean AppleTokenService appleTokenService() { return mock(AppleTokenService.class); }
        @Bean SignupTicketService signupTicketService() { return mock(SignupTicketService.class); }
        @Bean SsoIdentityService ssoIdentityService() { return mock(SsoIdentityService.class); }
        @Bean SsoOidcUserService ssoOidcUserService() { return mock(SsoOidcUserService.class); }
        @Bean UserService userService() { return mock(UserService.class); }
        @Bean TenantService tenantService() { return mock(TenantService.class); }
        @Bean SSOConfigService ssoConfigService() { return mock(SSOConfigService.class); }
        @Bean LoginAttemptLimiter loginAttemptLimiter() { return mock(LoginAttemptLimiter.class); }
        @Bean AuthAudit authAudit() { return mock(AuthAudit.class); }
    }
}
