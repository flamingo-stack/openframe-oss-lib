package com.openframe.authz.keys.signing;

import java.time.Duration;

/** The Cloud KMS reads and the signature an EC P-256 key version needs; the private key never leaves KMS. */
public interface KmsEcClient {

    KmsKeyVersion version(String versionName);

    String publicKeyPem(String versionName);

    /** DER-encoded ECDSA signature of a SHA-256 digest. */
    byte[] sign(String versionName, byte[] sha256Digest);

    /** Cloud KMS through its REST API with Workload Identity credentials, read on the first call. */
    static KmsEcClient gcp(Duration timeout) {
        throw new UnsupportedOperationException("not implemented");
    }
}
