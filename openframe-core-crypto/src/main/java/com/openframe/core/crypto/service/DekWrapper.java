package com.openframe.core.crypto.service;

/**
 * Wraps and unwraps data keys with a tenant's Cloud KMS key directly, so the caller learns whether the primary
 * version unwrapped a key (Tink's Aead hides it). Used by the rewrap job; failures are {@link
 * com.openframe.core.exception.EncryptionException}s with the same codes as the envelope cipher.
 */
public interface DekWrapper {

    Unwrapped unwrap(String keyUri, byte[] wrapped, byte[] associatedData);

    byte[] wrap(String keyUri, byte[] rawKey, byte[] associatedData);

    record Unwrapped(byte[] rawKey, boolean usedPrimary) {
    }
}
