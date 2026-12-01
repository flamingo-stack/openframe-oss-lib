package com.openframe.core.crypto.service;

import com.google.crypto.tink.KmsClient;
import com.openframe.core.exception.EncryptionException;
import com.openframe.core.exception.ErrorCode;
import org.springframework.security.crypto.encrypt.Encryptors;
import org.springframework.security.crypto.encrypt.TextEncryptor;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.util.Base64;

/**
 * Encrypts secrets stored in Mongo with envelope encryption under the tenant's own Cloud KMS key, bound to an
 * {@link EncryptionContext}. Values written before (AES-CBC under the password from config) carry no
 * {@link #ENVELOPE_PREFIX} and are read with that legacy password only. Without KMS the service runs in that legacy
 * mode alone.
 */
public class EncryptionService {

    public static final String ENVELOPE_PREFIX = "tk2:";
    private static final int ENVELOPE_PREFIX_LENGTH = ENVELOPE_PREFIX.length();

    private final TextEncryptor legacy;
    private final EnvelopeCipher envelope;
    private final boolean tinkWrite;

    public EncryptionService(String legacyPassword, String legacySalt) {
        this(legacyEncryptor(legacyPassword, legacySalt), null, false);
    }

    private EncryptionService(TextEncryptor legacy, EnvelopeCipher envelope, boolean tinkWrite) {
        this.legacy = legacy;
        this.envelope = envelope;
        this.tinkWrite = tinkWrite;
    }

    /** @param keyTemplate the tenant's KMS key name with {@code {tenantId}}; without a scheme it is Cloud KMS */
    public static EncryptionService withKms(KmsClient kms, String keyTemplate, boolean tinkWrite,
                                            String legacyPassword, String legacySalt) {
        return withKms(kms, keyTemplate, tinkWrite, legacyPassword, legacySalt, Clock.systemUTC());
    }

    public static EncryptionService withKms(KmsClient kms, String keyTemplate, boolean tinkWrite,
                                            String legacyPassword, String legacySalt, Clock clock) {
        if (kms == null) {
            throw new IllegalArgumentException("KMS client is required");
        }
        KmsKeyTemplate template = new KmsKeyTemplate(keyTemplate);
        TextEncryptor legacy = legacyPassword == null && legacySalt == null
                ? null
                : legacyEncryptor(legacyPassword, legacySalt);
        if (!tinkWrite && legacy == null) {
            throw new IllegalArgumentException("Writing the legacy format needs the legacy password and salt");
        }
        return new EncryptionService(legacy, new EnvelopeCipher(kms, template, clock), tinkWrite);
    }

    public String encrypt(String plainText, EncryptionContext context) {
        requireText(plainText, "Plain text");
        requireContext(context);
        if (!tinkWrite) {
            return encryptLegacy(plainText);
        }
        return encryptTink(plainText, context);
    }

    public String decrypt(String ciphertext, EncryptionContext context) {
        requireText(ciphertext, "Encrypted text");
        requireContext(context);
        return isLegacy(ciphertext) ? decryptLegacy(ciphertext) : decryptTink(ciphertext, context);
    }

    /** Whether {@link #encrypt} produces envelope values; migrations decide by this, not by the flag. */
    public boolean writesTink() {
        return tinkWrite;
    }

    public boolean isLegacy(String ciphertext) {
        return !ciphertext.startsWith(ENVELOPE_PREFIX);
    }

    /** Rewrites a legacy value as an envelope under the given context; an envelope value comes back as is. */
    public String reencrypt(String ciphertext, EncryptionContext context) {
        if (!isLegacy(ciphertext)) {
            return ciphertext;
        }
        if (envelope == null) {
            throw new IllegalStateException("Re-encryption needs Cloud KMS");
        }
        String plainText = decrypt(ciphertext, context);
        return encryptTink(plainText, context);
    }

    private String encryptTink(String plainText, EncryptionContext context) {
        try {
            byte[] plainBytes = plainText.getBytes(StandardCharsets.UTF_8);
            byte[] sealed = envelope.encrypt(plainBytes, context);
            return ENVELOPE_PREFIX + Base64.getEncoder().encodeToString(sealed);
        } catch (GeneralSecurityException e) {
            throw new EncryptionException(ErrorCode.ENCRYPTION_FAILED, "Failed to encrypt sensitive data", e);
        }
    }

    private String decryptTink(String ciphertext, EncryptionContext context) {
        if (envelope == null) {
            throw new EncryptionException(ErrorCode.DECRYPTION_FAILED, "No Cloud KMS to decrypt an envelope value");
        }
        try {
            String encoded = ciphertext.substring(ENVELOPE_PREFIX_LENGTH);
            byte[] sealed = Base64.getDecoder().decode(encoded);
            byte[] plainBytes = envelope.decrypt(sealed, context);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new EncryptionException(ErrorCode.DECRYPTION_FAILED, "Failed to decrypt sensitive data", e);
        }
    }

    private String encryptLegacy(String plainText) {
        try {
            return legacy.encrypt(plainText);
        } catch (RuntimeException e) {
            throw new EncryptionException(ErrorCode.ENCRYPTION_FAILED, "Failed to encrypt sensitive data", e);
        }
    }

    private String decryptLegacy(String ciphertext) {
        if (legacy == null) {
            throw new EncryptionException(ErrorCode.DECRYPTION_FAILED,
                    "Cannot decrypt a legacy value: no legacy password configured");
        }
        try {
            return legacy.decrypt(ciphertext);
        } catch (RuntimeException e) {
            throw new EncryptionException(ErrorCode.DECRYPTION_FAILED, "Failed to decrypt a legacy value", e);
        }
    }

    private static TextEncryptor legacyEncryptor(String password, String salt) {
        if (password == null || password.length() < 32) {
            throw new IllegalArgumentException("Encryption password must be at least 32 characters");
        }
        if (salt == null || salt.length() < 16) {
            throw new IllegalArgumentException("Encryption salt must be at least 16 characters (hex-encoded)");
        }
        return Encryptors.text(password, salt);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " cannot be null or empty");
        }
    }

    private static void requireContext(EncryptionContext context) {
        if (context == null) {
            throw new IllegalArgumentException("Encryption context is required");
        }
    }
}
