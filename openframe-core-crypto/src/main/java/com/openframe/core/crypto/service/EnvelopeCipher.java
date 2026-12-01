package com.openframe.core.crypto.service;

import com.google.crypto.tink.Aead;
import com.google.crypto.tink.KmsClient;
import com.openframe.core.crypto.internal.AesGcm;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;

import javax.crypto.SecretKey;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Envelope encryption under one Cloud KMS key per tenant. A value is sealed with a local data key (AES-256-GCM);
 * the data key, wrapped by the tenant's KMS key, travels inside the value: {@code [len][wrapped key][sealed]}.
 * Unwrapped keys are cached by tenant and wrapped bytes, so KMS is called once per data key, not per value.
 */
final class EnvelopeCipher {

    static final Duration WRITE_KEY_LIFETIME = Duration.ofHours(24);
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

    byte[] encrypt(byte[] plaintext, EncryptionContext context) throws GeneralSecurityException {
        WriteKey writeKey = writeKey(context.tenantId());
        byte[] sealed = AesGcm.encrypt(writeKey.key(), plaintext, context.associatedData());
        byte[] wrapped = writeKey.wrapped();
        return ByteBuffer.allocate(LENGTH_BYTES + wrapped.length + sealed.length)
                .putShort((short) wrapped.length).put(wrapped).put(sealed).array();
    }

    byte[] decrypt(byte[] envelope, EncryptionContext context) throws GeneralSecurityException {
        ByteBuffer buffer = ByteBuffer.wrap(envelope);
        if (buffer.remaining() < LENGTH_BYTES) {
            throw new GeneralSecurityException("Envelope too short");
        }
        int wrappedLength = Short.toUnsignedInt(buffer.getShort());
        if (wrappedLength == 0 || buffer.remaining() <= wrappedLength) {
            throw new GeneralSecurityException("Malformed envelope");
        }
        byte[] wrapped = new byte[wrappedLength];
        buffer.get(wrapped);
        byte[] sealed = new byte[buffer.remaining()];
        buffer.get(sealed);
        SecretKey key = readKey(context.tenantId(), wrapped);
        return AesGcm.decrypt(key, sealed, context.associatedData());
    }

    private WriteKey writeKey(String tenantId) {
        Instant now = clock.instant();
        return writeKeys.compute(tenantId, (id, current) ->
                current != null && current.validAt(now) ? current : newWriteKey(id, now));
    }

    private WriteKey newWriteKey(String tenantId, Instant now) {
        SecretKey key = AesGcm.newKey();
        try {
            byte[] wrapped = tenantKey(tenantId).encrypt(key.getEncoded(), wrapAssociatedData(tenantId));
            readKeys.put(new ReadKeyId(tenantId, wrapped), key);
            return new WriteKey(key, wrapped, now.plus(WRITE_KEY_LIFETIME));
        } catch (GeneralSecurityException e) {
            throw new EncryptionException(ErrorCode.ENCRYPTION_FAILED,
                    "Could not wrap a data key with the Cloud KMS key of tenant " + tenantId, e);
        }
    }

    private SecretKey readKey(String tenantId, byte[] wrapped) {
        ReadKeyId id = new ReadKeyId(tenantId, wrapped);
        SecretKey cached = readKeys.get(id);
        if (cached != null) {
            return cached;
        }
        try {
            byte[] raw = tenantKey(tenantId).decrypt(wrapped, wrapAssociatedData(tenantId));
            SecretKey key = AesGcm.key(raw);
            readKeys.put(id, key);
            return key;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new EncryptionException(ErrorCode.DECRYPTION_FAILED,
                    "Could not unwrap a data key with the Cloud KMS key of tenant " + tenantId, e);
        }
    }

    private Aead tenantKey(String tenantId) throws GeneralSecurityException {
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
            throw new GeneralSecurityException("Cloud KMS key of tenant " + tenantId + " is not available", e);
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

    private record ReadKeyId(String tenantId, ByteBuffer wrapped) {
        ReadKeyId(String tenantId, byte[] wrapped) {
            this(tenantId, ByteBuffer.wrap(wrapped.clone()));
        }
    }
}
