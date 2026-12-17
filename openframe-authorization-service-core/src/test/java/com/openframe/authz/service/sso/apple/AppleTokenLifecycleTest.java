package com.openframe.authz.service.sso.apple;

import com.openframe.core.crypto.kms.FakeKmsClient;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.audit.AuditRecorder;
import com.openframe.authz.config.oidc.AppleSSOProperties;
import com.openframe.authz.service.auth.strategy.AppleClientSecretFactory;
import com.openframe.authz.service.auth.strategy.AppleClientSecrets;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.authz.service.user.UserService;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.core.exception.EncryptionException;
import com.openframe.data.document.auth.AppleUserToken;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.sso.SSOConfig;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.auth.AppleUserTokenRepository;
import com.openframe.data.repository.auth.AuthUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.security.KeyPair;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.openframe.audit.AuditOutcomeResolver.UNEXPECTED_FAILURE_REASON;
import static com.openframe.authz.support.SsoTestFixtures.activeUser;
import static com.openframe.authz.support.SsoTestFixtures.authentication;
import static com.openframe.authz.support.SsoTestFixtures.oidcUser;
import static com.openframe.authz.support.TestTokens.ecKeyPair;
import static com.openframe.authz.support.TestTokens.pkcs8Pem;
import static com.openframe.core.crypto.service.SecretPurpose.APPLE_REFRESH_TOKEN;
import static com.openframe.core.crypto.service.SecretPurpose.SSO_CLIENT_SECRET;
import static com.openframe.data.document.audit.AuditAction.USER_APPLE_TOKEN_REVOKE;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AppleTokenLifecycleTest {

    private static final String REVOKE_URL = "https://appleid.apple.com/auth/revoke";

    private final AppleUserTokenRepository tokenRepository = mock(AppleUserTokenRepository.class);
    private static final EncryptionContext TOKEN_CONTEXT = EncryptionContext.forTenant("t", APPLE_REFRESH_TOKEN);

    private final EncryptionService encryption = tinkEncryption();
    private final SSOConfigService ssoConfigService = mock(SSOConfigService.class);
    private final AppleClientSecrets clientSecrets = mock(AppleClientSecrets.class);
    private final AuditRecorder auditRecorder = mock(AuditRecorder.class);
    private MockRestServiceServer apple;
    private AppleTokenService tokenService;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        apple = MockRestServiceServer.bindTo(builder).build();
        tokenService = new AppleTokenService(tokenRepository, encryption, ssoConfigService, clientSecrets,
                new AppleSSOProperties(), builder, auditRecorder);
    }

    private static EncryptionService tinkEncryption() {
        return EncryptionService.withKms(new FakeKmsClient(), "fake-kms://tenant-{tenantId}", true, null, null);
    }

    private AppleUserToken storedToken() {
        return storedToken(encryption.encrypt("apple-refresh", TOKEN_CONTEXT));
    }

    private AppleUserToken storedToken(String encryptedRefreshToken) {
        return AppleUserToken.builder().id("doc").tenantId("t").userId("u-1").clientId("com.openframe.app")
                .refreshToken(encryptedRefreshToken).build();
    }

    private void appleConfigured() {
        SSOConfig cfg = new SSOConfig();
        cfg.setTeamId("TEAM");
        cfg.setKeyId("KEY");
        when(ssoConfigService.getEffectiveSSOConfig("t", "apple")).thenReturn(Optional.of(cfg));
        when(clientSecrets.clientSecret(cfg, "com.openframe.app")).thenReturn("secret-jwt");
    }

    @Test
    void shouldStoreRefreshTokenEncryptedAndIgnoreBlank() {
        when(tokenRepository.findByUserId("u-1")).thenReturn(Optional.empty());

        tokenService.store("t", "u-1", "com.openframe.app", "apple-refresh");
        tokenService.store("t", "u-1", "com.openframe.app", " ");

        verify(tokenRepository).save(org.mockito.ArgumentMatchers.argThat(doc ->
                !doc.getRefreshToken().equals("apple-refresh")
                        && encryption.decrypt(doc.getRefreshToken(), TOKEN_CONTEXT).equals("apple-refresh")
                        && doc.getUserId().equals("u-1")));
    }

    @Test
    void shouldStoreRefreshTokenOnlyReadableForItsTenantAndPurpose() {
        when(tokenRepository.findByUserId("u-1")).thenReturn(Optional.empty());

        tokenService.store("t", "u-1", "com.openframe.app", "apple-refresh");

        ArgumentCaptor<AppleUserToken> saved = ArgumentCaptor.forClass(AppleUserToken.class);
        verify(tokenRepository).save(saved.capture());
        String stored = saved.getValue().getRefreshToken();
        assertThat(stored).doesNotContain("apple-refresh");
        assertThat(encryption.decrypt(stored, TOKEN_CONTEXT)).isEqualTo("apple-refresh");
        assertThatThrownBy(() -> encryption.decrypt(stored, EncryptionContext.forTenant("other", APPLE_REFRESH_TOKEN)))
                .isInstanceOf(EncryptionException.class);
        assertThatThrownBy(() -> encryption.decrypt(stored, EncryptionContext.forTenant("t", SSO_CLIENT_SECRET)))
                .isInstanceOf(EncryptionException.class);
    }

    @Test
    void shouldNotRevokeNorForgetTokenEncryptedForAnotherTenant() {
        appleConfigured();
        AppleUserToken token = storedToken(encryption.encrypt("apple-refresh",
                EncryptionContext.forTenant("other", APPLE_REFRESH_TOKEN)));

        assertThat(tokenService.revokeAndForget(token)).isFalse();
        verify(tokenRepository, never()).delete(any());
        apple.verify();
    }

    @Test
    void shouldNotRevokeTokenEncryptedForAnotherPurpose() {
        appleConfigured();
        AppleUserToken token = storedToken(encryption.encrypt("apple-refresh",
                EncryptionContext.forTenant("t", SSO_CLIENT_SECRET)));

        assertThat(tokenService.revokeAndForget(token)).isFalse();
        verify(tokenRepository, never()).delete(any());
        apple.verify();
    }

    @Test
    void shouldNeverFailSignInWhenStoringFails() {
        when(tokenRepository.findByUserId("u-1")).thenThrow(new IllegalStateException("db"));

        assertThatCode(() -> tokenService.store("t", "u-1", "c", "r")).doesNotThrowAnyException();
    }

    @Test
    void shouldRevokeAtAppleThenForget() {
        appleConfigured();
        AppleUserToken token = storedToken();
        apple.expect(requestTo(REVOKE_URL))
                .andExpect(content().formDataContains(Map.of("client_id", "com.openframe.app", "client_secret", "secret-jwt",
                        "token", "apple-refresh", "token_type_hint", "refresh_token")))
                .andRespond(withSuccess());

        assertThat(tokenService.revokeAndForget(token)).isTrue();
        verify(tokenRepository).delete(token);
        apple.verify();
    }

    @Test
    void shouldKeepTokenForRetryWhenAppleFails() {
        appleConfigured();
        AppleUserToken token = storedToken();
        apple.expect(requestTo(REVOKE_URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(tokenService.revokeAndForget(token)).isFalse();
        verify(tokenRepository, never()).delete(any());
    }

    // CU-17tkuw6g459 criterion 12: a KMS outage must not lose the token that still has to be revoked
    @Test
    void shouldKeepTokenForRetryWhenKmsCannotSignTheClientSecret() {
        SSOConfig cfg = new SSOConfig();
        cfg.setTeamId("TEAM");
        cfg.setKeyId("KEY");
        when(ssoConfigService.getEffectiveSSOConfig("t", "apple")).thenReturn(Optional.of(cfg));
        when(clientSecrets.clientSecret(cfg, "com.openframe.app"))
                .thenThrow(new IllegalStateException("Cloud KMS could not sign with projects/p/cryptoKeyVersions/1"));
        AppleUserToken token = storedToken();

        assertThat(tokenService.revokeAndForget(token)).isFalse();
        verify(tokenRepository, never()).delete(any());
        apple.verify();
    }

    // Review CU-17tkuw6g459 #1: a flag on with no key version is a broken key, not "Apple is off": keep for retry
    @Test
    void shouldKeepTokenForRetryWhenTheKmsFlagIsOnButAppleIsNotConfigured() {
        AppleSSOProperties props = new AppleSSOProperties();
        props.getKms().setEnabled(true);
        AppleTokenService kmsOn = new AppleTokenService(tokenRepository, encryption, ssoConfigService, clientSecrets,
                props, RestClient.builder(), auditRecorder);
        when(ssoConfigService.getEffectiveSSOConfig("t", "apple")).thenReturn(Optional.empty());

        assertThat(kmsOn.revokeAndForget(storedToken())).isFalse();
        verify(tokenRepository, never()).delete(any());
    }

    @Test
    void shouldForgetTokenWithoutRevocationWhenAppleIsNotConfigured() {
        // Pinned: with no key material the token is dropped rather than retried forever.
        when(ssoConfigService.getEffectiveSSOConfig("t", "apple")).thenReturn(Optional.empty());
        AppleUserToken token = storedToken();

        assertThat(tokenService.revokeAndForget(token)).isTrue();
        verify(tokenRepository).delete(token);
    }

    @Test
    void revokeAndForget_appleNotConfigured_recordsTokenDroppedUnrevoked() {
        when(ssoConfigService.getEffectiveSSOConfig("t", "apple")).thenReturn(Optional.empty());

        tokenService.revokeAndForget(storedToken());

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).record(entry.capture());
        assertThat(entry.getValue().getDetails()).containsEntry("revokedWithApple", false);
    }

    @Test
    void revokeAndForget_tokenDropped_resolvesStoredFailureOfThatUser() {
        when(ssoConfigService.getEffectiveSSOConfig("t", "apple")).thenReturn(Optional.empty());

        tokenService.revokeAndForget(storedToken());

        verify(auditRecorder).failureResolved(USER_APPLE_TOKEN_REVOKE, "u-1");
    }

    @Test
    void revokeAndForget_appleKeySetupBroken_recordsFailureNamedByExceptionClass() {
        SSOConfig cfg = new SSOConfig();
        cfg.setTeamId(" ");
        cfg.setKeyId("KEY");
        when(ssoConfigService.getEffectiveSSOConfig("t", "apple")).thenReturn(Optional.of(cfg));
        when(clientSecrets.clientSecret(cfg, "com.openframe.app"))
                .thenThrow(new IllegalArgumentException("Apple SSO config is missing teamId or keyId"));

        tokenService.revokeAndForget(storedToken());

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).recordUnresolvedFailure(entry.capture(), eq("u-1"));
        assertThat(entry.getValue())
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(FAILURE, UNEXPECTED_FAILURE_REASON);
    }

    @Test
    void shouldSweepOnlyTokensOfDeletedOrMissingUsers() {
        AppleTokenService service = mock(AppleTokenService.class);
        AuthUserRepository users = mock(AuthUserRepository.class);
        AppleUserToken ofActive = AppleUserToken.builder().userId("active").build();
        AppleUserToken ofDeleted = AppleUserToken.builder().userId("deleted").build();
        AppleUserToken ofMissing = AppleUserToken.builder().userId("missing").build();
        AuthUser deleted = activeUser("deleted", "t", "d@x.com");
        deleted.setStatus(UserStatus.DELETED);
        when(tokenRepository.findAll()).thenReturn(List.of(ofActive, ofDeleted, ofMissing));
        when(users.findById("active")).thenReturn(Optional.of(activeUser("active", "t", "a@x.com")));
        when(users.findById("deleted")).thenReturn(Optional.of(deleted));
        when(users.findById("missing")).thenReturn(Optional.empty());

        new AppleTokenRevocationScheduler(tokenRepository, users, service).revokeTokensOfDeletedUsers();

        verify(service).revokeAndForget(ofDeleted);
        verify(service).revokeAndForget(ofMissing);
        verify(service, never()).revokeAndForget(ofActive);
    }

    @Test
    void shouldCaptureWebRefreshTokenOnlyForAppleWithActiveUser() {
        OAuth2AuthorizedClientRepository clients = mock(OAuth2AuthorizedClientRepository.class);
        UserService userService = mock(UserService.class);
        AppleTokenService service = mock(AppleTokenService.class);
        AppleWebTokenCapture capture = new AppleWebTokenCapture(clients, userService, service);
        var appleAuth = authentication("apple", oidcUser(Map.of("email", "A@privaterelay.appleid.com")));
        ClientRegistration registration = ClientRegistration.withRegistrationId("apple").clientId("com.openframe.web")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri("https://a/cb")
                .authorizationUri("https://idp/a").tokenUri("https://idp/t").build();
        OAuth2AuthorizedClient authorized = new OAuth2AuthorizedClient(registration, "p",
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "at", Instant.now(), Instant.now().plusSeconds(60)),
                new OAuth2RefreshToken("apple-refresh", Instant.now()));
        MockHttpServletRequest request = new MockHttpServletRequest();
        when(clients.loadAuthorizedClient(eq("apple"), any(), any())).thenReturn(authorized);
        when(userService.findActiveByEmail("a@privaterelay.appleid.com")).thenReturn(Optional.of(activeUser("u-1", "t", "a@x.com")));

        capture.captureIfApple(request, appleAuth);
        capture.captureIfApple(request, authentication("google", oidcUser(Map.of("email", "a@x.com"))));

        verify(service).store("t", "u-1", "com.openframe.web", "apple-refresh");
        verify(clients, never()).loadAuthorizedClient(eq("google"), any(), any());
    }

    @Test
    void shouldCaptureWebRefreshTokenForBoundAccountNotTheIdpEmail() {
        OAuth2AuthorizedClientRepository clients = mock(OAuth2AuthorizedClientRepository.class);
        UserService userService = mock(UserService.class);
        AppleTokenService service = mock(AppleTokenService.class);
        AppleWebTokenCapture capture = new AppleWebTokenCapture(clients, userService, service);
        var relayAuth = authentication("apple", oidcUser(Map.of("email", "relay@privaterelay.appleid.com")));
        var boundAuth = authentication("apple", oidcUser(Map.of("of_account_email", "invited@acme.com")));
        ClientRegistration registration = ClientRegistration.withRegistrationId("apple").clientId("com.openframe.web")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri("https://a/cb")
                .authorizationUri("https://idp/a").tokenUri("https://idp/t").build();
        OAuth2AuthorizedClient authorized = new OAuth2AuthorizedClient(registration, "p",
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "at", Instant.now(), Instant.now().plusSeconds(60)),
                new OAuth2RefreshToken("apple-refresh", Instant.now()));
        MockHttpServletRequest request = new MockHttpServletRequest();
        when(clients.loadAuthorizedClient("apple", relayAuth, request)).thenReturn(authorized);
        when(userService.findActiveByEmail("invited@acme.com")).thenReturn(Optional.of(activeUser("u-2", "t-2", "invited@acme.com")));
        SecurityContextHolder.getContext().setAuthentication(boundAuth);

        try {
            capture.captureIfApple(request, relayAuth);
        } finally {
            SecurityContextHolder.clearContext();
        }

        verify(service).store("t-2", "u-2", "com.openframe.web", "apple-refresh");
        verify(userService, never()).findActiveByEmail("relay@privaterelay.appleid.com");
    }

    @Test
    void shouldMintEs256ClientSecretForApple() throws Exception {
        KeyPair keys = ecKeyPair();
        String pemWithEscapedNewlines = pkcs8Pem(keys).replace("\n", "\\n");

        String secret = new AppleClientSecretFactory().mint("TEAM", "KEY", pemWithEscapedNewlines, "com.openframe.app");

        SignedJWT jwt = SignedJWT.parse(secret);
        assertThat(jwt.getHeader().getAlgorithm().getName()).isEqualTo("ES256");
        assertThat(jwt.getHeader().getKeyID()).isEqualTo("KEY");
        assertThat(jwt.getJWTClaimsSet().getIssuer()).isEqualTo("TEAM");
        assertThat(jwt.getJWTClaimsSet().getSubject()).isEqualTo("com.openframe.app");
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly("https://appleid.apple.com");
        assertThat(jwt.getJWTClaimsSet().getExpirationTime().toInstant()).isBefore(Instant.now().plusSeconds(301));
        assertThat(jwt.verify(new com.nimbusds.jose.crypto.ECDSAVerifier((java.security.interfaces.ECPublicKey) keys.getPublic())))
                .isTrue();
    }

    @Test
    void shouldRequireTeamAndKeyIdForClientSecret() {
        assertThatThrownBy(() -> new AppleClientSecretFactory().mint(" ", "KEY", "pem", "c"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AppleClientSecretFactory().mint("TEAM", null, "pem", "c"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AppleClientSecretFactory().mint("TEAM", "KEY", "not a pem", "c"))
                .isInstanceOf(IllegalStateException.class);
    }
}
