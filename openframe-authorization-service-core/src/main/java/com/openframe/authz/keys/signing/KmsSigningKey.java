package com.openframe.authz.keys.signing;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** A tenant key whose private half stays in Cloud KMS: every signature is one asymmetricSign call. */
record KmsSigningKey(String tenantId, String kid, String version, KmsSigningClient kms) implements SigningKey {

    @Override
    public byte[] sign(byte[] signingInput) {
        try {
            return kms.sign(version, sha256(signingInput));
        } catch (RuntimeException e) {
            throw new IllegalStateException("Cloud KMS signing failed for tenantId='" + tenantId + "' version='" + version
                    + "'", e);
        }
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
