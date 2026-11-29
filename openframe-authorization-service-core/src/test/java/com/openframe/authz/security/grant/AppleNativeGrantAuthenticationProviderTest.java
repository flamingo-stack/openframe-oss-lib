package com.openframe.authz.security.grant;

import com.openframe.authz.config.tenant.TenantContext;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.security.AuthAudit.SignIn;
import com.openframe.authz.service.sso.SsoIdentityService;
import com.openframe.authz.service.sso.SsoOidcUserService;
import com.openframe.authz.service.sso.apple.AppleAuthorizationCodeClient;
import com.openframe.authz.service.sso.apple.AppleNativeTokenVerifier;
import com.openframe.authz.service.sso.apple.AppleTokenService;
import com.openframe.authz.service.user.UserService;
import com.openframe.data.document.auth.AuthUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;

import java.util.List;
import java.util.Optional;

import static com.openframe.authz.support.SsoTestFixtures.activeUser;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppleNativeGrantAuthenticationProviderTest {

    private static final String TENANT = "tenant-1";
    private static final String TOKEN_EMAIL = "tim@privaterelay.appleid.com";
    private static final RegisteredClient CLIENT = RegisteredClient.withId("rc-1").clientId("bff")
            .authorizationGrantType(AppleNativeGrantAuthenticationToken.GRANT_TYPE).scope("openid").build();
    private static final Jwt IDENTITY_TOKEN = Jwt.withTokenValue("identity-token").header("alg", "RS256")
            .subject("apple-sub").audience(List.of("com.openframe.app"))
            .claim("email", TOKEN_EMAIL).claim("email_verified", true).build();

    @Mock
    private AppleNativeTokenVerifier tokenVerifier;
    @Mock
    private AppleAuthorizationCodeClient codeClient;
    @Mock
    private AppleTokenService appleTokenService;
    @Mock
    private SsoIdentityService ssoIdentityService;
    @Mock
    private SsoOidcUserService ssoOidcUserService;
    @Mock
    private UserService userService;
    @Mock
    private OAuth2AuthorizationService authorizationService;
    @Mock
    private OAuth2TokenGenerator<OAuth2Token> tokenGenerator;
    @Mock
    private AuthAudit authAudit;
    @Mock
    private SignIn signIn;

    private AppleNativeGrantAuthenticationProvider provider;

    @BeforeEach
    void setUp() {
        provider = new AppleNativeGrantAuthenticationProvider(tokenVerifier, codeClient, appleTokenService,
                ssoIdentityService, ssoOidcUserService, userService, authorizationService, tokenGenerator, authAudit);
        TenantContext.setTenantId(TENANT);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void authenticate_appleRejectsTheAuthorizationCode_signInAttemptedByTheTokenEmail() {
        OAuth2AuthenticationException codeRejected = new OAuth2AuthenticationException(
                new OAuth2Error("invalid_grant", "Apple rejected the authorization code.", null));
        when(tokenVerifier.verify("identity-token", "nonce")).thenReturn(IDENTITY_TOKEN);
        when(codeClient.redeemAndVerify("com.openframe.app", "auth-code", "apple-sub", TENANT)).thenThrow(codeRejected);

        assertThatThrownBy(() -> provider.authenticate(request(), signIn)).isSameAs(codeRejected);

        verify(signIn).setEmail(TOKEN_EMAIL);
    }

    @Test
    void authenticate_emailVerificationWriteFails_signInResolvedToTheAccount() {
        AuthUser account = activeUser("user-1", TENANT, "tim@acme.com");
        DataAccessResourceFailureException outage = new DataAccessResourceFailureException("Mongo is down");
        when(tokenVerifier.verify("identity-token", "nonce")).thenReturn(IDENTITY_TOKEN);
        when(ssoOidcUserService.resolveOrProvision(TENANT, "apple", TOKEN_EMAIL, "Tim", "Cook"))
                .thenReturn(Optional.of(account));
        doThrow(outage).when(userService).markEmailVerified("user-1", "apple");

        assertThatThrownBy(() -> provider.authenticate(request(), signIn)).isSameAs(outage);

        verify(signIn).setAccount(account);
    }

    private static AppleNativeGrantAuthenticationToken request() {
        OAuth2ClientAuthenticationToken client =
                new OAuth2ClientAuthenticationToken(CLIENT, ClientAuthenticationMethod.CLIENT_SECRET_BASIC, "secret");
        return new AppleNativeGrantAuthenticationToken(client, "identity-token", "auth-code", "nonce", "Tim", "Cook");
    }
}
