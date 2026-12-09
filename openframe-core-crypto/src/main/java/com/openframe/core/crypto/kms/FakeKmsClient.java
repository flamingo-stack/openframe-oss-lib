package com.openframe.core.crypto.kms;

import com.google.crypto.tink.Aead;
import com.google.crypto.tink.KmsClient;
import com.openframe.core.crypto.internal.AesGcm;
import com.openframe.core.crypto.service.DekWrapper;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * In-memory stand-in for Cloud KMS, for local runs and tests only: every key URI gets an AES key derived from a
 * fixed seed, so values survive restarts and separate instances read each other. Not secret by design.
 */
public class FakeKmsClient implements KmsClient, DekWrapper {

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
        byte[] derived = derive(keyUri);
        SecretKey key = AesGcm.key(derived);
        return new Aead() {
            @Override
            public byte[] encrypt(byte[] plaintext, byte[] associatedData) {
                return AesGcm.encrypt(key, plaintext, associatedData);
            }

            @Override
            // Tink's Aead contract, as Cloud KMS: a value that does not open is a GeneralSecurityException
            public byte[] decrypt(byte[] ciphertext, byte[] associatedData) throws GeneralSecurityException {
                try {
                    return AesGcm.decrypt(key, ciphertext, associatedData);
                } catch (EncryptionException e) {
                    throw new GeneralSecurityException(e.getMessage(), e);
                }
            }
        };
    }

    // one version only: always the primary, so a rewrap run under the fake has nothing to do
    @Override
    public Unwrapped unwrap(String keyUri, byte[] wrapped, byte[] associatedData) {
        try {
            Aead aead = getAead(keyUri);
            byte[] rawKey = aead.decrypt(wrapped, associatedData);
            return new Unwrapped(rawKey, true);
        } catch (GeneralSecurityException e) {
            throw new EncryptionException(ErrorCode.DECRYPTION_FAILED, "Not a ciphertext of " + keyUri, e);
        }
    }

    @Override
    public byte[] wrap(String keyUri, byte[] rawKey, byte[] associatedData) {
        try {
            Aead aead = getAead(keyUri);
            return aead.encrypt(rawKey, associatedData);
        } catch (GeneralSecurityException e) {
            throw new EncryptionException(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE, e.getMessage(), e);
        }
    }

    private byte[] derive(String keyUri) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        SecretKeySpec seedKey = new SecretKeySpec(seed, "HmacSHA256");
        mac.init(seedKey);
        byte[] uriBytes = keyUri.getBytes(StandardCharsets.UTF_8);
        return mac.doFinal(uriBytes);
    }
}
