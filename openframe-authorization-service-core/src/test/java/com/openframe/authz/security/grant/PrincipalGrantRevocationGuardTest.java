package com.openframe.authz.security.grant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrincipalGrantRevocationGuardTest {

    private static final String REFRESH_TOKEN = "refresh-token-value";
    private static final AuthorizationGrantType PERSON_GRANT = new AuthorizationGrantType("urn:test:person");

    @Mock private AuthenticationProvider delegate;
    @Mock private OAuth2AuthorizationService authorizationService;
    @Mock private PrincipalGrant personGrant;
    @Mock private Authentication revoked;

    private PrincipalGrantRevocationGuard guard;
    private RegisteredClient gatewayClient;
    private OAuth2TokenRevocationAuthenticationToken request;

    @BeforeEach
    void setUp() {
        gatewayClient = RegisteredClient.withId("rc-gateway").clientId("openframe-gateway")
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(PERSON_GRANT)
                .redirectUri("https://shared.example/oauth/callback")
                .build();
        OAuth2ClientAuthenticationToken client = new OAuth2ClientAuthenticationToken(gatewayClient,
                ClientAuthenticationMethod.CLIENT_SECRET_BASIC, null);
        request = new OAuth2TokenRevocationAuthenticationToken(REFRESH_TOKEN, client, "refresh_token");
        List<PrincipalGrant> grants = List.of(personGrant);
        PrincipalGrants principalGrants = new PrincipalGrants(grants);
        guard = new PrincipalGrantRevocationGuard(delegate, authorizationService, principalGrants);
    }

    @Test
    void authenticate_tokenOfASessionBegunWithAPrincipalGrant_nothingRevoked() {
        // setup
        OAuth2Authorization personSession = session(PERSON_GRANT);
        when(authorizationService.findByToken(REFRESH_TOKEN, OAuth2TokenType.REFRESH_TOKEN)).thenReturn(personSession);
        when(personGrant.owns(PERSON_GRANT)).thenReturn(true);

        // execution
        Authentication result = guard.authenticate(request);

        // verifications
        assertThat(result).isSameAs(request);
        verify(delegate, never()).authenticate(request);
    }

    @Test
    void authenticate_tokenOfAStaffSession_revokedByTheDelegate() {
        // setup
        OAuth2Authorization staffSession = session(AuthorizationGrantType.AUTHORIZATION_CODE);
        when(authorizationService.findByToken(REFRESH_TOKEN, OAuth2TokenType.REFRESH_TOKEN)).thenReturn(staffSession);
        when(personGrant.owns(AuthorizationGrantType.AUTHORIZATION_CODE)).thenReturn(false);
        when(delegate.authenticate(request)).thenReturn(revoked);

        // execution
        Authentication result = guard.authenticate(request);

        // verifications
        assertThat(result).isSameAs(revoked);
    }

    @Test
    void authenticate_unknownToken_leftToTheDelegate() {
        // setup
        when(authorizationService.findByToken(REFRESH_TOKEN, OAuth2TokenType.REFRESH_TOKEN)).thenReturn(null);
        when(authorizationService.findByToken(REFRESH_TOKEN, null)).thenReturn(null);
        when(delegate.authenticate(request)).thenReturn(request);

        // execution
        Authentication result = guard.authenticate(request);

        // verifications
        assertThat(result).isSameAs(request);
        verify(delegate).authenticate(request);
    }

    @Test
    void authenticate_notARevocationRequest_leftToTheDelegate() {
        // setup
        Authentication other = new UsernamePasswordAuthenticationToken("someone", null);
        when(delegate.authenticate(other)).thenReturn(other);

        // execution
        Authentication result = guard.authenticate(other);

        // verifications
        assertThat(result).isSameAs(other);
        verify(authorizationService, never()).findByToken(REFRESH_TOKEN, null);
    }

    @Test
    void supports_always_whatTheDelegateSupports() {
        // setup
        when(delegate.supports(OAuth2TokenRevocationAuthenticationToken.class)).thenReturn(true);

        // execution
        boolean supported = guard.supports(OAuth2TokenRevocationAuthenticationToken.class);

        // verifications
        assertThat(supported).isTrue();
    }

    private OAuth2Authorization session(AuthorizationGrantType begunWith) {
        return OAuth2Authorization.withRegisteredClient(gatewayClient)
                .id("session-1")
                .principalName("principal-1")
                .authorizationGrantType(begunWith)
                .build();
    }
}
