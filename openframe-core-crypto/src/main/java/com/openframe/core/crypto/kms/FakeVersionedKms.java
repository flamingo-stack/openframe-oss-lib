package com.openframe.core.crypto.kms;

import com.google.crypto.tink.Aead;
import com.google.crypto.tink.KmsClient;
import com.openframe.core.crypto.internal.AesGcm;
import com.openframe.core.crypto.service.DekWrapper;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;

import javax.crypto.AEADBadTagException;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory Cloud KMS with key versions, for tests of the rewrap job only: {@link #rotate()} makes a new primary
 * version, {@link #disable(int)} turns one off. A ciphertext starts with the number of the version that made it.
 */
public class FakeVersionedKms implements KmsClient, DekWrapper {

    private static final byte[] SEED = "openframe-fake-versioned-kms".getBytes(StandardCharsets.UTF_8);

    private final Set<Integer> disabled = new HashSet<>();
    private final AtomicInteger unwrapCalls = new AtomicInteger();
    private final AtomicInteger wrapCalls = new AtomicInteger();
    private volatile int primary = 1;
    private volatile boolean failing;

    public synchronized void rotate() {
        primary++;
    }

    public synchronized void disable(int version) {
        disabled.add(version);
    }

    public void failing(boolean failing) {
        this.failing = failing;
    }

    public int unwrapCalls() {
        return unwrapCalls.get();
    }

    public int wrapCalls() {
        return wrapCalls.get();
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
    public Aead getAead(String keyUri) {
        return new Aead() {
            @Override
            public byte[] encrypt(byte[] plaintext, byte[] associatedData) throws GeneralSecurityException {
                return seal(keyUri, plaintext, associatedData);
            }

            @Override
            public byte[] decrypt(byte[] ciphertext, byte[] associatedData) throws GeneralSecurityException {
                return open(keyUri, ciphertext, associatedData);
            }
        };
    }

    @Override
    public Unwrapped unwrap(String keyUri, byte[] wrapped, byte[] associatedData) {
        unwrapCalls.incrementAndGet();
        try {
            byte[] raw = open(keyUri, wrapped, associatedData);
            return new Unwrapped(raw, wrapped[0] == primary);
        } catch (AEADBadTagException e) {
            throw new EncryptionException(ErrorCode.DECRYPTION_FAILED, "Not a ciphertext of " + keyUri, e);
        } catch (GeneralSecurityException e) {
            throw new EncryptionException(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE, e.getMessage(), e);
        }
    }

    @Override
    public byte[] wrap(String keyUri, byte[] rawKey, byte[] associatedData) {
        wrapCalls.incrementAndGet();
        try {
            return seal(keyUri, rawKey, associatedData);
        } catch (GeneralSecurityException e) {
            throw new EncryptionException(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE, e.getMessage(), e);
        }
    }

    private byte[] seal(String keyUri, byte[] plaintext, byte[] associatedData) throws GeneralSecurityException {
        requireAvailable();
        int version = primary;
        byte[] sealed = AesGcm.encrypt(key(keyUri, version), plaintext, associatedData);
        byte[] out = new byte[sealed.length + 1];
        out[0] = (byte) version;
        System.arraycopy(sealed, 0, out, 1, sealed.length);
        return out;
    }

    private byte[] open(String keyUri, byte[] ciphertext, byte[] associatedData) throws GeneralSecurityException {
        requireAvailable();
        int version = ciphertext[0];
        if (version < 1 || version > primary) {
            throw new AEADBadTagException("Unknown key version");
        }
        synchronized (this) {
            if (disabled.contains(version)) {
                throw new GeneralSecurityException("FAILED_PRECONDITION: key version " + version + " is disabled");
            }
        }
        try {
            return AesGcm.decrypt(key(keyUri, version), Arrays.copyOfRange(ciphertext, 1, ciphertext.length),
                    associatedData);
        } catch (EncryptionException e) {
            throw (AEADBadTagException) new AEADBadTagException(e.getMessage()).initCause(e);
        }
    }

    private void requireAvailable() throws GeneralSecurityException {
        if (failing) {
            throw new GeneralSecurityException("UNAVAILABLE: fake KMS is down");
        }
    }

    private static SecretKey key(String keyUri, int version) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SEED, "HmacSHA256"));
        return AesGcm.key(mac.doFinal((keyUri + "#" + version).getBytes(StandardCharsets.UTF_8)));
    }
}
