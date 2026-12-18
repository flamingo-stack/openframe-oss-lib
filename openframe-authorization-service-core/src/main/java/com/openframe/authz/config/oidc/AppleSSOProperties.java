package com.openframe.authz.config.oidc;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Sign in with Apple. Single fixed issuer — no per-tenant endpoint templating.
 * <p>
 * Apple has no static client secret: the inherited {@code defaultClientSecret} slot holds the
 * {@code .p8} "Sign in with Apple" private key (PEM), and the actual {@code client_secret} is an
 * ES256 JWT minted from it per request ({@code iss} = team ID, {@code kid} = key ID). With {@code kms.enabled} the
 * secret is signed by a Cloud KMS key instead and the .p8 is ignored.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Component
@ConfigurationProperties(prefix = "openframe.sso.apple")
public class AppleSSOProperties extends AbstractOidcProviderProperties {

    public static final String APPLE = "apple";

    @Override
    public String providerId() {
        return APPLE;
    }

    /** Apple additionally needs teamId and keyId, and the .p8 or, with KMS signing on, the KMS key version. */
    @Override
    public boolean isConfigured() {
        boolean signer = kms.isEnabled() ? notBlank(kms.getKeyVersion()) : super.isConfigured();
        return signer && notBlank(getDefaultClientId()) && notBlank(getDefaultTeamId()) && notBlank(getDefaultKeyId());
    }

    /** With KMS signing on, the .p8 is never handed out, even while it is still configured. */
    @Override
    public String getDefaultClientSecret() {
        return kms.isEnabled() ? null : super.getDefaultClientSecret();
    }

    /** Whether a .p8 is configured, whatever the KMS flag says. */
    public boolean hasPrivateKeyConfigured() {
        return notBlank(super.getDefaultClientSecret());
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /** Apple Developer Team ID — the issuer of the client-secret JWT. */
    private String defaultTeamId;

    /** Key ID of the .p8 key — the {@code kid} header of the client-secret JWT. */
    private String defaultKeyId;

    /**
     * iOS app bundle ids accepted as {@code aud} by the native identity-token exchange
     * (e.g. {@code ai.openframe.mobile.dev}). The native Sign in with Apple sheet issues tokens
     * whose audience is the app's bundle id, NOT the web flow's Services ID. Empty list disables
     * the native exchange.
     */
    private java.util.List<String> nativeClientIds = java.util.List.of();

    /** CU-17tkuw6g459: the default app's client secret signed by a Cloud KMS key instead of the .p8. */
    private Kms kms = new Kms();

    @Data
    public static class Kms {
        private boolean enabled;
        /** Full resource name of the EC_SIGN_P256_SHA256 key version. */
        private String keyVersion;
        private java.time.Duration timeout = java.time.Duration.ofSeconds(3);
    }
}
