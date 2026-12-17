package com.openframe.authz.service.auth.strategy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.authz.config.oidc.AppleSSOProperties;
import com.openframe.authz.keys.signing.FakeKmsEcClient;
import com.openframe.authz.keys.signing.KmsEs256Signer;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.data.document.sso.SSOConfig;
import com.openframe.data.document.tenant.SSOPerTenantConfig;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.time.Duration;
import java.time.Instant;

import static com.openframe.authz.keys.signing.FakeKmsEcClient.VERSION;
import static com.openframe.authz.service.auth.strategy.AppleClientSecretFactory.APPLE_ISSUER;
import static com.openframe.authz.support.TestTokens.ecKeyPair;
import static com.openframe.authz.support.TestTokens.pkcs8Pem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Criteria 2, 3, 4, 7, 10, 11, 13 and 16 of CU-17tkuw6g459. */
class AppleClientSecretsTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");
    private static final String WEB_CLIENT = "ai.openframe.signin";
    private static final String NATIVE_CLIENT = "ai.openframe.mobile";

    private final SSOConfigService ssoConfigService = mock(SSOConfigService.class);
    private final AppleClientSecretFactory factory = new AppleClientSecretFactory();
    private final FakeKmsEcClient kms = new FakeKmsEcClient();
    private final AppleClientSecretCacheTest.MutableClock clock = new AppleClientSecretCacheTest.MutableClock(T0);
    private final KeyPair defaultP8 = ecKeyPair();

    private AppleClientSecrets secrets(boolean kmsOn) {
        AppleSSOProperties props = new AppleSSOProperties();
        props.getKms().setEnabled(kmsOn);
        props.getKms().setKeyVersion(VERSION);
        return new AppleClientSecrets(props, ssoConfigService, factory, kmsOn ? new KmsEs256Signer(kms, VERSION) : null,
                clock);
    }

    private SSOConfig defaultConfig() {
        SSOConfig cfg = new SSOConfig();
        cfg.setProvider("apple");
        cfg.setClientId(WEB_CLIENT);
        cfg.setTeamId("TEAM");
        cfg.setKeyId("KEY");
        return cfg;
    }

    private static SSOPerTenantConfig tenantConfig(String tenantId, String encryptedP8) {
        SSOPerTenantConfig cfg = new SSOPerTenantConfig();
        cfg.setTenantId(tenantId);
        cfg.setProvider("apple");
        cfg.setClientId("com.acme.signin");
        cfg.setClientSecret(encryptedP8);
        cfg.setTeamId("ACMETEAM");
        cfg.setKeyId("ACMEKEY");
        return cfg;
    }

    private void decryptsTo(SSOConfig cfg, KeyPair p8) {
        when(ssoConfigService.getDecryptedClientSecret(cfg)).thenReturn(pkcs8Pem(p8));
    }

    private static JWTClaimsSet verified(String secret, PublicKey key) throws Exception {
        SignedJWT jwt = SignedJWT.parse(secret);
        assertThat(jwt.verify(new ECDSAVerifier((ECPublicKey) key))).isTrue();
        return jwt.getJWTClaimsSet();
    }

    private static Duration lifetime(JWTClaimsSet claims) {
        return Duration.between(claims.getIssueTime().toInstant(), claims.getExpirationTime().toInstant());
    }

    @Test
    void withTheFlagOffEveryCallIsANewP8SignatureForFiveMinutes() throws Exception {
        SSOConfig cfg = defaultConfig();
        decryptsTo(cfg, defaultP8);
        AppleClientSecrets secrets = secrets(false);

        String first = secrets.clientSecret(cfg, WEB_CLIENT);
        secrets.clientSecret(cfg, WEB_CLIENT);

        assertThat(lifetime(verified(first, defaultP8.getPublic()))).isEqualTo(Duration.ofMinutes(5));
        verify(ssoConfigService, times(2)).getDecryptedClientSecret(cfg);
        assertThat(kms.signCalls).hasValue(0);
    }

    @Test
    void withTheFlagOnTheDefaultAppsSecretIsSignedInKmsWithTheSameHeaderAndClaims() throws Exception {
        String secret = secrets(true).clientSecret(defaultConfig(), WEB_CLIENT);

        SignedJWT jwt = SignedJWT.parse(secret);
        assertThat(jwt.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.ES256);
        assertThat(jwt.getHeader().getKeyID()).isEqualTo("KEY");
        JWTClaimsSet claims = verified(secret, kms.publicKey());
        assertThat(claims.getIssuer()).isEqualTo("TEAM");
        assertThat(claims.getSubject()).isEqualTo(WEB_CLIENT);
        assertThat(claims.getAudience()).containsExactly(APPLE_ISSUER);
        assertThat(claims.getIssueTime().toInstant()).isEqualTo(T0);
        assertThat(lifetime(claims)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void withTheFlagOnTheDefaultAppsPrivateKeyIsNeverRead() {
        secrets(true).clientSecret(defaultConfig(), WEB_CLIENT);

        verify(ssoConfigService, never()).getDecryptedClientSecret(any());
    }

    @Test
    void withTheFlagOnASecondCallWithinTheLifetimeDoesNotCallKms() {
        AppleClientSecrets secrets = secrets(true);
        String first = secrets.clientSecret(defaultConfig(), WEB_CLIENT);
        clock.set(T0.plus(Duration.ofMinutes(30)));

        assertThat(secrets.clientSecret(defaultConfig(), WEB_CLIENT)).isEqualTo(first);
        assertThat(kms.signCalls).hasValue(1);
    }

    @Test
    void withTheFlagOnATenantsOwnAppIsSignedWithItsP8AndNotInKms() throws Exception {
        KeyPair acmeP8 = ecKeyPair();
        SSOPerTenantConfig cfg = tenantConfig("acme", "enc-acme");
        decryptsTo(cfg, acmeP8);

        String secret = secrets(true).clientSecret(cfg, "com.acme.signin");

        JWTClaimsSet claims = verified(secret, acmeP8.getPublic());
        assertThat(claims.getIssuer()).isEqualTo("ACMETEAM");
        assertThat(kms.signCalls).hasValue(0);
    }

    @Test
    void withTheFlagOnAKmsErrorFailsWithoutFallingBackToTheP8() {
        kms.failSign = true;

        assertThatThrownBy(() -> secrets(true).clientSecret(defaultConfig(), WEB_CLIENT))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(VERSION);
        verify(ssoConfigService, never()).getDecryptedClientSecret(any());
    }

    @Test
    void withTheFlagOnAndNoKmsSignerTheDefaultAppRefusesNamingTheMissingKeyVersion() {
        AppleSSOProperties props = new AppleSSOProperties();
        props.getKms().setEnabled(true);
        AppleClientSecrets secrets = new AppleClientSecrets(props, ssoConfigService, factory, null, clock);

        assertThatThrownBy(() -> secrets.clientSecret(defaultConfig(), WEB_CLIENT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("openframe.sso.apple.kms.key-version");
        verify(ssoConfigService, never()).getDecryptedClientSecret(any());
    }

    @Test
    void eachClientIdGetsItsOwnSecret() throws Exception {
        AppleClientSecrets secrets = secrets(true);

        String web = secrets.clientSecret(defaultConfig(), WEB_CLIENT);
        String nativeApp = secrets.clientSecret(defaultConfig(), NATIVE_CLIENT);

        assertThat(verified(web, kms.publicKey()).getSubject()).isEqualTo(WEB_CLIENT);
        assertThat(verified(nativeApp, kms.publicKey()).getSubject()).isEqualTo(NATIVE_CLIENT);
        assertThat(kms.signCalls).hasValue(2);
    }

    @Test
    void twoTenantsWithTheSameTeamKeyAndClientNeverShareASecret() throws Exception {
        KeyPair realP8 = ecKeyPair();
        KeyPair otherP8 = ecKeyPair();
        SSOPerTenantConfig owner = tenantConfig("owner", "enc");
        SSOPerTenantConfig copycat = tenantConfig("copycat", "enc");
        decryptsTo(owner, realP8);
        decryptsTo(copycat, otherP8);
        AppleClientSecrets secrets = secrets(true);

        String ownerSecret = secrets.clientSecret(owner, "com.acme.signin");
        String copycatSecret = secrets.clientSecret(copycat, "com.acme.signin");

        verified(ownerSecret, realP8.getPublic());
        verified(copycatSecret, otherP8.getPublic());
        verify(ssoConfigService).getDecryptedClientSecret(owner);
        verify(ssoConfigService).getDecryptedClientSecret(copycat);
    }

    @Test
    void aTenantsNewP8GivesANewSecretAtOnce() throws Exception {
        KeyPair oldP8 = ecKeyPair();
        KeyPair newP8 = ecKeyPair();
        SSOPerTenantConfig before = tenantConfig("acme", "enc-old");
        SSOPerTenantConfig after = tenantConfig("acme", "enc-new");
        decryptsTo(before, oldP8);
        decryptsTo(after, newP8);
        AppleClientSecrets secrets = secrets(true);

        secrets.clientSecret(before, "com.acme.signin");
        String secret = secrets.clientSecret(after, "com.acme.signin");

        verified(secret, newP8.getPublic());
    }

    @Test
    void aTenantsCachedSecretIsServedWithoutDecryptingTheP8Again() {
        SSOPerTenantConfig cfg = tenantConfig("acme", "enc-acme");
        decryptsTo(cfg, ecKeyPair());
        AppleClientSecrets secrets = secrets(true);

        String first = secrets.clientSecret(cfg, "com.acme.signin");
        clock.set(T0.plus(Duration.ofMinutes(30)));

        assertThat(secrets.clientSecret(cfg, "com.acme.signin")).isEqualTo(first);
        verify(ssoConfigService, times(1)).getDecryptedClientSecret(cfg);
    }

    @Test
    void aTenantsSecretLivesOneHourWithTheFlagOn() throws Exception {
        KeyPair acmeP8 = ecKeyPair();
        SSOPerTenantConfig cfg = tenantConfig("acme", "enc-acme");
        decryptsTo(cfg, acmeP8);

        String secret = secrets(true).clientSecret(cfg, "com.acme.signin");

        assertThat(lifetime(verified(secret, acmeP8.getPublic()))).isEqualTo(Duration.ofHours(1));
    }
}
