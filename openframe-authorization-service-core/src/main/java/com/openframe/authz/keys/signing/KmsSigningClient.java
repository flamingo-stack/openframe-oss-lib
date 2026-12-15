package com.openframe.authz.keys.signing;

/**
 * The Cloud KMS operations tenant token signing needs. Versions are named by their full resource name; the private
 * key never leaves KMS.
 */
public interface KmsSigningClient {

    /** Stands in while no Cloud KMS client is configured; any call fails, so no KMS key can sign or be created. */
    KmsSigningClient UNAVAILABLE = new KmsSigningClient() {
        @Override
        public String createVersion(String keyName) {
            throw unavailable();
        }

        @Override
        public String publicKeyPem(String versionName) {
            throw unavailable();
        }

        @Override
        public byte[] sign(String versionName, byte[] sha256Digest) {
            throw unavailable();
        }

        @Override
        public void disableVersion(String versionName) {
            throw unavailable();
        }

        private static IllegalStateException unavailable() {
            return new IllegalStateException("Cloud KMS signing is not configured: security.signing.kms-key-template");
        }
    };

    /** Creates a new version of the key and returns its resource name once it can sign. */
    String createVersion(String keyName);

    String publicKeyPem(String versionName);

    /** RSASSA-PKCS1-v1_5 signature of a SHA-256 digest. */
    byte[] sign(String versionName, byte[] sha256Digest);

    /** Disables a version; it is never destroyed here. */
    void disableVersion(String versionName);
}
