package com.openframe.authz.service.auth.strategy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.jca.JCAContext;
import com.nimbusds.jose.util.Base64URL;
import com.openframe.authz.config.oidc.AppleSSOProperties;
import com.openframe.authz.keys.signing.KmsEs256Signer;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.data.document.sso.SSOConfig;
import com.openframe.data.document.tenant.SSOPerTenantConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Set;

/**
 * The Apple client secret for a config and client id: the one entry point of the web, native and revocation flows.
 * With the KMS flag off, every call mints from the .p8 as before. With it on, the default app signs in Cloud KMS, a
 * tenant's own app with its .p8, and both are cached for an hour.
 */
@Component
public class AppleClientSecrets {

    static final Duration CACHED_LIFETIME = Duration.ofHours(1);
    static final Duration REFRESH_AHEAD = Duration.ofMinutes(10);

    private final AppleSSOProperties props;
    private final SSOConfigService ssoConfigService;
    private final AppleClientSecretFactory factory;
    private final KmsEs256Signer kms;
    private final Clock clock;
    private final AppleClientSecretCache cache;

    @Autowired
    public AppleClientSecrets(AppleSSOProperties props, SSOConfigService ssoConfigService,
                              AppleClientSecretFactory factory, ObjectProvider<KmsEs256Signer> kms) {
        this(props, ssoConfigService, factory, kms.getIfAvailable(), Clock.systemUTC());
    }

    AppleClientSecrets(AppleSSOProperties props, SSOConfigService ssoConfigService, AppleClientSecretFactory factory,
                       KmsEs256Signer kms, Clock clock) {
        this.props = props;
        this.ssoConfigService = ssoConfigService;
        this.factory = factory;
        this.kms = kms;
        this.clock = clock;
        this.cache = new AppleClientSecretCache(clock, REFRESH_AHEAD);
    }

    public String clientSecret(SSOConfig cfg, String clientId) {
        if (!props.getKms().isEnabled()) {
            return factory.mint(cfg.getTeamId(), cfg.getKeyId(), ssoConfigService.getDecryptedClientSecret(cfg), clientId);
        }
        if (cfg instanceof SSOPerTenantConfig tenant) {
            TenantApp key = new TenantApp(tenant.getTenantId(), sha256(tenant.getClientSecret()), cfg.getTeamId(),
                    cfg.getKeyId(), clientId);
            return cache.get(key, () -> factory.mint(cfg.getTeamId(), cfg.getKeyId(),
                    ssoConfigService.getDecryptedClientSecret(cfg), clientId, clock.instant(), CACHED_LIFETIME));
        }
        if (kms == null) {
            throw new IllegalStateException("Apple client secret signing in Cloud KMS is on, but "
                    + "openframe.sso.apple.kms.key-version is not set");
        }
        DefaultApp key = new DefaultApp(kms.versionName(), cfg.getTeamId(), cfg.getKeyId(), clientId);
        return cache.get(key, () -> factory.mint(cfg.getTeamId(), cfg.getKeyId(), clientId, new KmsJwsSigner(kms),
                clock.instant(), CACHED_LIFETIME));
    }

    // The ciphertext's hash, not the tenant id alone: a new or re-encrypted .p8 gets a new secret at once
    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(String.valueOf(value).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record DefaultApp(String kmsVersion, String teamId, String keyId, String clientId) {
    }

    private record TenantApp(String tenantId, String secretHash, String teamId, String keyId, String clientId) {
    }

    private static final class KmsJwsSigner implements JWSSigner {

        private final KmsEs256Signer kms;
        private final JCAContext jcaContext = new JCAContext();

        KmsJwsSigner(KmsEs256Signer kms) {
            this.kms = kms;
        }

        @Override
        public Base64URL sign(JWSHeader header, byte[] signingInput) {
            return Base64URL.encode(kms.sign(signingInput));
        }

        @Override
        public Set<JWSAlgorithm> supportedJWSAlgorithms() {
            return Set.of(JWSAlgorithm.ES256);
        }

        @Override
        public JCAContext getJCAContext() {
            return jcaContext;
        }
    }
}
