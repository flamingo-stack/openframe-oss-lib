package com.openframe.authz.keys.signing;

/** ES256 signatures from one Cloud KMS EC_SIGN_P256_SHA256 key version. */
public class KmsEs256Signer {

    public static final String ALGORITHM = "EC_SIGN_P256_SHA256";

    private final KmsEcClient kms;
    private final String versionName;

    public KmsEs256Signer(KmsEcClient kms, String versionName) {
        this.kms = kms;
        this.versionName = versionName;
    }

    public String versionName() {
        return versionName;
    }

    /** The JOSE (R||S, 64 bytes) signature of the signing input. */
    public byte[] sign(byte[] signingInput) {
        throw new UnsupportedOperationException("not implemented");
    }

    /** Checks the version can sign: enabled, the right algorithm, and a test signature verifies. */
    public void check() {
        throw new UnsupportedOperationException("not implemented");
    }
}
