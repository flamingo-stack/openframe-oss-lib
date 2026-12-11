package com.openframe.core.crypto.service;

import com.google.api.client.googleapis.json.GoogleJsonError;
import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.crypto.tink.Aead;
import com.google.crypto.tink.KmsClient;
import com.openframe.core.crypto.internal.AesGcm;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;

import javax.crypto.AEADBadTagException;
import javax.crypto.SecretKey;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Envelope encryption under one Cloud KMS key per tenant. A value is sealed with a local data key (AES-256-GCM);
 * the data key, wrapped by the tenant's KMS key, travels inside the value: {@code [len][wrapped key][sealed]}.
 * A new data key is unwrapped through KMS once before first use, so nothing is written that KMS cannot read back.
 * Unwrapped keys are cached by tenant and wrapped bytes, so KMS is called once per data key, not per value.
 * A KMS outage or missing key/permission is {@link ErrorCode#ENCRYPTION_KEY_UNAVAILABLE}; a value that does not
 * belong to the context (another tenant, purpose or a broken value) is {@link ErrorCode#DECRYPTION_FAILED}.
 */
final class EnvelopeCipher {

    static final Duration WRITE_KEY_LIFETIME = Duration.ofHours(24);
    private static final String INVALID_ARGUMENT = "INVALID_ARGUMENT";
    private static final int MAX_CACHED_READ_KEYS = 4096;
    private static final int LENGTH_BYTES = Short.BYTES;

    private final KmsClient kms;
    private final KmsKeyTemplate template;
    private final Clock clock;
    private final Map<String, Aead> tenantKeys = new ConcurrentHashMap<>();
    private final Map<String, WriteKey> writeKeys = new ConcurrentHashMap<>();
    private final Map<ReadKeyId, SecretKey> readKeys = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<ReadKeyId, SecretKey> eldest) {
            return size() > MAX_CACHED_READ_KEYS;
        }
    });

    EnvelopeCipher(KmsClient kms, KmsKeyTemplate template, Clock clock) {
        this.kms = kms;
        this.template = template;
        this.clock = clock;
    }

    byte[] encrypt(byte[] plaintext, EncryptionContext context) {
        String tenantId = context.tenantId();
        WriteKey writeKey = writeKey(tenantId);
        SecretKey dataKey = writeKey.key();
        byte[] associatedData = context.associatedData();
        byte[] sealed = AesGcm.encrypt(dataKey, plaintext, associatedData);
        return assemble(writeKey.wrapped(), sealed);
    }

    byte[] decrypt(byte[] envelope, EncryptionContext context) {
        Parsed parsed = parse(envelope);
        String tenantId = context.tenantId();
        SecretKey key = readKey(tenantId, parsed.wrapped());
        byte[] associatedData = context.associatedData();
        return AesGcm.decrypt(key, parsed.sealed(), associatedData);
    }

    /**
     * The envelope with its data key wrapped again by the primary version of the tenant's KMS key, or empty when the
     * primary version wraps it already. Only the header changes: the data key and the sealed part stay as they are.
     * {@code rewrapped} remembers each wrapped key of a run, so KMS is called once per data key.
     */
    Optional<byte[]> rewrap(byte[] envelope, String tenantId, DekWrapper wrapper,
                            Map<ReadKeyId, Optional<byte[]>> rewrapped) {
        Parsed parsed = parse(envelope);
        ReadKeyId id = new ReadKeyId(tenantId, parsed.wrapped());
        Optional<byte[]> newWrapped = rewrapped.get(id);
        if (newWrapped == null) {
            newWrapped = wrapWithPrimary(tenantId, parsed.wrapped(), wrapper);
            rewrapped.put(id, newWrapped);
        }
        return newWrapped.map(wrapped -> assemble(wrapped, parsed.sealed()));
    }

    private Optional<byte[]> wrapWithPrimary(String tenantId, byte[] wrapped, DekWrapper wrapper) {
        String keyUri = template.keyUri(tenantId);
        byte[] associatedData = wrapAssociatedData(tenantId);
        DekWrapper.Unwrapped unwrapped = wrapper.unwrap(keyUri, wrapped, associatedData);
        if (unwrapped.usedPrimary()) {
            return Optional.empty();
        }
        byte[] rawKey = unwrapped.rawKey();
        byte[] newWrapped = wrapper.wrap(keyUri, rawKey, associatedData);
        // read back the way every service reads, before anything is written with it
        try {
            verifyUnwrap(tenantKey(tenantId), newWrapped, rawKey, associatedData);
        } catch (GeneralSecurityException | RuntimeException e) {
            throw unavailable("read back a rewrapped data key with", tenantId, e);
        }
        return Optional.of(newWrapped);
    }

    private static byte[] assemble(byte[] wrapped, byte[] sealed) {
        return ByteBuffer.allocate(LENGTH_BYTES + wrapped.length + sealed.length)
                .putShort((short) wrapped.length).put(wrapped).put(sealed).array();
    }

    private static Parsed parse(byte[] envelope) {
        ByteBuffer buffer = ByteBuffer.wrap(envelope);
        if (buffer.remaining() < LENGTH_BYTES) {
            throw malformed("Envelope too short");
        }
        short lengthField = buffer.getShort();
        int wrappedLength = Short.toUnsignedInt(lengthField);
        if (wrappedLength == 0 || buffer.remaining() <= wrappedLength) {
            throw malformed("Malformed envelope");
        }
        byte[] wrapped = new byte[wrappedLength];
        buffer.get(wrapped);
        byte[] sealed = new byte[buffer.remaining()];
        buffer.get(sealed);
        return new Parsed(wrapped, sealed);
    }

    private static EncryptionException malformed(String reason) {
        return new EncryptionException(ErrorCode.DECRYPTION_FAILED, reason);
    }

    // The KMS call stays outside the map's lock: a slow key of one tenant must not hold the writes of others.
    // Two threads rotating at once both wrap a key; either one is valid, the last one stays.
    private WriteKey writeKey(String tenantId) {
        Instant now = clock.instant();
        WriteKey current = writeKeys.get(tenantId);
        if (current != null && current.validAt(now)) {
            return current;
        }
        WriteKey fresh = newWriteKey(tenantId, now);
        writeKeys.put(tenantId, fresh);
        return fresh;
    }

    private WriteKey newWriteKey(String tenantId, Instant now) {
        SecretKey key = AesGcm.newKey();
        Aead tenantKey = tenantKey(tenantId);
        byte[] rawKey = key.getEncoded();
        byte[] associatedData = wrapAssociatedData(tenantId);
        try {
            byte[] wrapped = tenantKey.encrypt(rawKey, associatedData);
            verifyUnwrap(tenantKey, wrapped, rawKey, associatedData);
            ReadKeyId id = new ReadKeyId(tenantId, wrapped);
            readKeys.put(id, key);
            Instant expiresAt = now.plus(WRITE_KEY_LIFETIME);
            return new WriteKey(key, wrapped, expiresAt);
        } catch (GeneralSecurityException | RuntimeException e) {
            throw unavailable("wrap a data key with", tenantId, e);
        }
    }

    // Nothing is sealed with a data key KMS will not give back: a key that wraps but cannot unwrap (no decrypt
    // permission, a wrong key) would leave every value written with it unreadable.
    private static void verifyUnwrap(Aead tenantKey, byte[] wrapped, byte[] rawKey, byte[] associatedData)
            throws GeneralSecurityException {
        byte[] unwrapped = tenantKey.decrypt(wrapped, associatedData);
        if (!MessageDigest.isEqual(rawKey, unwrapped)) {
            throw new GeneralSecurityException("Cloud KMS unwrapped a different data key");
        }
    }

    private SecretKey readKey(String tenantId, byte[] wrapped) {
        ReadKeyId id = new ReadKeyId(tenantId, wrapped);
        SecretKey cached = readKeys.get(id);
        if (cached != null) {
            return cached;
        }
        Aead tenantKey = tenantKey(tenantId);
        byte[] associatedData = wrapAssociatedData(tenantId);
        try {
            byte[] raw = tenantKey.decrypt(wrapped, associatedData);
            SecretKey key = AesGcm.key(raw);
            readKeys.put(id, key);
            return key;
        } catch (GeneralSecurityException | RuntimeException e) {
            if (isForeignValue(e)) {
                throw new EncryptionException(ErrorCode.DECRYPTION_FAILED,
                        "The data key does not unwrap under the Cloud KMS key of tenant " + tenantId, e);
            }
            throw unavailable("unwrap a data key with", tenantId, e);
        }
    }

    private static EncryptionException unavailable(String action, String tenantId, Throwable cause) {
        return new EncryptionException(ErrorCode.ENCRYPTION_KEY_UNAVAILABLE,
                "Could not " + action + " the Cloud KMS key of tenant " + tenantId, cause);
    }

    // KMS answers a ciphertext of another key with INVALID_ARGUMENT, the fake KMS with a bad GCM tag. Other 400s
    // (FAILED_PRECONDITION: key version disabled or scheduled for destruction) mean the key is unavailable.
    private static boolean isForeignValue(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof IllegalArgumentException || t instanceof AEADBadTagException) {
                return true;
            }
            if (t instanceof GoogleJsonResponseException kms) {
                GoogleJsonError error = kms.getDetails();
                Object status = error == null ? null : error.get("status");
                return INVALID_ARGUMENT.equals(status);
            }
        }
        return false;
    }

    private Aead tenantKey(String tenantId) {
        Aead cached = tenantKeys.get(tenantId);
        if (cached != null) {
            return cached;
        }
        String keyUri = template.keyUri(tenantId);
        try {
            Aead aead = kms.getAead(keyUri);
            tenantKeys.put(tenantId, aead);
            return aead;
        } catch (GeneralSecurityException | RuntimeException e) {
            throw unavailable("reach", tenantId, e);
        }
    }

    private static byte[] wrapAssociatedData(String tenantId) {
        return ("openframe-dek\u0000" + tenantId).getBytes(StandardCharsets.UTF_8);
    }

    private record WriteKey(SecretKey key, byte[] wrapped, Instant expiresAt) {
        boolean validAt(Instant now) {
            return now.isBefore(expiresAt);
        }
    }

    private record Parsed(byte[] wrapped, byte[] sealed) {
    }

    record ReadKeyId(String tenantId, ByteBuffer wrapped) {
        ReadKeyId(String tenantId, byte[] wrapped) {
            this(tenantId, ByteBuffer.wrap(wrapped.clone()));
        }
    }
}
