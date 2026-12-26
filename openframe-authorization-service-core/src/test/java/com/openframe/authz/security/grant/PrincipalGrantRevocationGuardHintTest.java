package com.openframe.authz.security.grant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationProvider;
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
class PrincipalGrantRevocationGuardHintTest {

    private static final String TOKEN = "presented-token-value";
    private static final AuthorizationGrantType PERSON_GRANT = new AuthorizationGrantType("urn:test:person");

    @Mock
    private AuthenticationProvider delegate;
    @Mock
    private OAuth2AuthorizationService authorizationService;
    @Mock
    private PrincipalGrant personGrant;

    private PrincipalGrantRevocationGuard guard;
    private OAuth2ClientAuthenticationToken client;
    private OAuth2Authorization personSession;

    @BeforeEach
    void setUp() {
        RegisteredClient gatewayClient = RegisteredClient.withId("rc-gateway").clientId("openframe-gateway")
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(PERSON_GRANT)
                .redirectUri("https://shared.example/oauth/callback")
                .build();
        client = new OAuth2ClientAuthenticationToken(gatewayClient, ClientAuthenticationMethod.CLIENT_SECRET_BASIC, null);
        personSession = OAuth2Authorization.withRegisteredClient(gatewayClient)
                .id("session-1")
                .principalName("account-1")
                .authorizationGrantType(PERSON_GRANT)
                .build();
        List<PrincipalGrant> grants = List.of(personGrant);
        PrincipalGrants principalGrants = new PrincipalGrants(grants);
        guard = new PrincipalGrantRevocationGuard(delegate, authorizationService, principalGrants);
    }

    @Test
    void authenticate_requestHintsARefreshToken_tokenLookedUpAsARefreshTokenOnly() {
        // setup
        OAuth2TokenRevocationAuthenticationToken request =
                new OAuth2TokenRevocationAuthenticationToken(TOKEN, client, "refresh_token");
        when(authorizationService.findByToken(TOKEN, OAuth2TokenType.REFRESH_TOKEN)).thenReturn(personSession);
        when(personGrant.owns(PERSON_GRANT)).thenReturn(true);

        // execution
        Authentication result = guard.authenticate(request);

        // verifications
        assertThat(result).isSameAs(request);
        verify(authorizationService, never()).findByToken(TOKEN, null);
        verify(delegate, never()).authenticate(request);
    }

    @Test
    void authenticate_requestHintsAnAccessToken_tokenLookedUpAsAnAccessTokenOnly() {
        // setup
        OAuth2TokenRevocationAuthenticationToken request =
                new OAuth2TokenRevocationAuthenticationToken(TOKEN, client, "access_token");
        when(authorizationService.findByToken(TOKEN, OAuth2TokenType.ACCESS_TOKEN)).thenReturn(personSession);
        when(personGrant.owns(PERSON_GRANT)).thenReturn(true);

        // execution
        Authentication result = guard.authenticate(request);

        // verifications
        assertThat(result).isSameAs(request);
        verify(authorizationService, never()).findByToken(TOKEN, null);
        verify(delegate, never()).authenticate(request);
    }

    @Test
    void authenticate_hintedLookupFindsNothing_tokenLookedUpAgainWithoutTheHintSoAWrongHintCannotPassTheGuard() {
        // setup
        OAuth2TokenRevocationAuthenticationToken request =
                new OAuth2TokenRevocationAuthenticationToken(TOKEN, client, "refresh_token");
        when(authorizationService.findByToken(TOKEN, OAuth2TokenType.REFRESH_TOKEN)).thenReturn(null);
        when(authorizationService.findByToken(TOKEN, null)).thenReturn(personSession);
        when(personGrant.owns(PERSON_GRANT)).thenReturn(true);

        // execution
        Authentication result = guard.authenticate(request);

        // verifications
        assertThat(result).isSameAs(request);
        verify(authorizationService).findByToken(TOKEN, OAuth2TokenType.REFRESH_TOKEN);
        verify(delegate, never()).authenticate(request);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "id_token", "REFRESH_TOKEN"})
    void authenticate_noHintOrOneThatNamesNoKnownTokenType_tokenLookedUpOnceWithoutAHint(String hint) {
        // setup
        OAuth2TokenRevocationAuthenticationToken request = new OAuth2TokenRevocationAuthenticationToken(TOKEN, client, hint);
        when(authorizationService.findByToken(TOKEN, null)).thenReturn(personSession);
        when(personGrant.owns(PERSON_GRANT)).thenReturn(true);

        // execution
        Authentication result = guard.authenticate(request);

        // verifications
        assertThat(result).isSameAs(request);
        verify(authorizationService).findByToken(TOKEN, null);
    }
}
