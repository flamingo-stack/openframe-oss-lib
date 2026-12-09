package com.openframe.authz.keys.signing;

import lombok.extern.slf4j.Slf4j;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** A tenant key whose private half stays in Cloud KMS: every signature is one asymmetricSign call. */
@Slf4j
record KmsSigningKey(String tenantId, String kid, String version, KmsSigningClient kms) implements SigningKey {

    @Override
    public byte[] sign(byte[] signingInput) {
        // only while pods disagree on the switch can a pod with it off meet a KMS key: that needs the template
        if (kms == null) {
            throw new IllegalStateException("Signing key " + kid + " is in Cloud KMS but no KMS client is configured "
                    + "(security.signing.kms-key-template)");
        }
        try {
            return kms.sign(version, sha256(signingInput));
        } catch (RuntimeException e) {
            log.error("Cloud KMS signing failed for tenantId='{}' version='{}'", tenantId, version, e);
            throw e;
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
