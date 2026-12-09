package com.openframe.authz.keys.signing;

/**
 * The Cloud KMS operations tenant token signing needs. Versions are named by their full resource name; the private
 * key never leaves KMS.
 */
public interface KmsSigningClient {

    /** Creates a new version of the key and returns its resource name once it can sign. */
    String createVersion(String keyName);

    String publicKeyPem(String versionName);

    /** RSASSA-PKCS1-v1_5 signature of a SHA-256 digest. */
    byte[] sign(String versionName, byte[] sha256Digest);

    /** Disables a version; it is never destroyed here. */
    void disableVersion(String versionName);
}
