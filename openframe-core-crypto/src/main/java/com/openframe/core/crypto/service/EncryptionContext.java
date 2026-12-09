package com.openframe.core.crypto.service;

import java.nio.charset.StandardCharsets;

/**
 * Who a secret belongs to and what it is. Bound into every Tink ciphertext as associated data: a value only
 * decrypts under the context it was encrypted with, and the tenant picks the Cloud KMS key.
 */
public record EncryptionContext(String tenantId, SecretPurpose purpose) {

    public EncryptionContext {
        if (purpose == null) {
            throw new IllegalArgumentException("Secret purpose is required");
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Tenant id is required");
        }
    }

    public static EncryptionContext forTenant(String tenantId, SecretPurpose purpose) {
        return new EncryptionContext(tenantId, purpose);
    }

    byte[] associatedData() {
        return (tenantId + '\u0000' + purpose.name()).getBytes(StandardCharsets.UTF_8);
    }
}
