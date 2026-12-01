package com.openframe.core.crypto.kms;

import com.google.crypto.tink.Aead;
import com.google.crypto.tink.KmsClient;
import com.openframe.core.crypto.internal.AesGcm;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * In-memory stand-in for Cloud KMS, for local runs and tests only: every key URI gets an AES key derived from a
 * fixed seed, so values survive restarts and separate instances read each other. Not secret by design.
 */
public class FakeKmsClient implements KmsClient {

    private static final String DEFAULT_SEED = "openframe-fake-kms";

    private final byte[] seed;

    public FakeKmsClient() {
        this(DEFAULT_SEED);
    }

    public FakeKmsClient(String seed) {
        this.seed = seed.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public boolean doesSupport(String keyUri) {
        return keyUri != null && !keyUri.isBlank();
    }

    @Override
    public KmsClient withCredentials(String credentialPath) {
        return this;
    }

    @Override
    public KmsClient withDefaultCredentials() {
        return this;
    }

    @Override
    public Aead getAead(String keyUri) throws GeneralSecurityException {
        SecretKey key = AesGcm.key(derive(keyUri));
        return new Aead() {
            @Override
            public byte[] encrypt(byte[] plaintext, byte[] associatedData) throws GeneralSecurityException {
                return AesGcm.encrypt(key, plaintext, associatedData);
            }

            @Override
            public byte[] decrypt(byte[] ciphertext, byte[] associatedData) throws GeneralSecurityException {
                return AesGcm.decrypt(key, ciphertext, associatedData);
            }
        };
    }

    private byte[] derive(String keyUri) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(seed, "HmacSHA256"));
        return mac.doFinal(keyUri.getBytes(StandardCharsets.UTF_8));
    }
}
