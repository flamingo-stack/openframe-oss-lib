package com.openframe.core.crypto.config;

import com.google.crypto.tink.KmsClient;
import com.google.crypto.tink.integration.gcpkms.GcpKmsClient;
import com.openframe.core.crypto.kms.FakeKmsClient;
import com.openframe.core.crypto.service.DekWrapper;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.core.crypto.service.GcpDekWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.util.StringUtils;

import java.security.GeneralSecurityException;

/**
 * Builds {@link EncryptionService}. With {@code security.encryption.kms-key-template} each tenant's secrets are
 * sealed under that tenant's Cloud KMS key; {@code fake-kms.enabled} swaps Cloud KMS for an in-memory fake, for
 * local runs and tests, never with {@code required}. Without a template it stays in the legacy mode, unless
 * {@code required} or {@code tink-write.enabled} is set. {@code legacy-read.enabled=false} drops the legacy
 * password, so unmarked values are refused.
 */
@Slf4j
@Configuration
public class EncryptionConfiguration {

    private static final String TEMPLATE_PROPERTY = "security.encryption.kms-key-template";

    @Bean
    public EncryptionService encryptionService(
            @Value("${security.encryption.kms-key-template:}") String keyTemplate,
            @Value("${security.encryption.fake-kms.enabled:false}") boolean fakeKms,
            @Value("${security.encryption.required:false}") boolean required,
            @Value("${security.encryption.tink-write.enabled:false}") boolean tinkWrite,
            @Value("${security.encryption.legacy-read.enabled:true}") boolean legacyRead,
            @Value("${security.encryption.password:}") String legacyPassword,
            @Value("${security.encryption.salt:}") String legacySalt,
            ObjectProvider<KmsClient> kmsClient) {
        if (!StringUtils.hasText(keyTemplate)) {
            if (required) {
                throw new IllegalStateException(TEMPLATE_PROPERTY + " is required but not set");
            }
            if (tinkWrite) {
                throw new IllegalStateException(
                        "security.encryption.tink-write.enabled=true needs " + TEMPLATE_PROPERTY);
            }
            log.warn("No Cloud KMS key template configured: running in the legacy encryption mode");
            return new EncryptionService(legacyPassword, legacySalt);
        }
        if (fakeKms && required) {
            throw new IllegalStateException(
                    "security.encryption.fake-kms.enabled=true is not allowed with security.encryption.required=true");
        }
        if (!legacyRead && !tinkWrite) {
            throw new IllegalStateException(
                    "security.encryption.legacy-read.enabled=false needs security.encryption.tink-write.enabled=true");
        }
        KmsClient kms = fakeKms ? fakeKms() : kmsClient.getIfAvailable(EncryptionConfiguration::gcpKmsClient);
        log.info("Per-tenant Cloud KMS encryption on; envelope writes {}, legacy reads {}",
                onOff(tinkWrite), onOff(legacyRead));
        String password = legacyRead ? blankToNull(legacyPassword) : null;
        String salt = legacyRead ? blankToNull(legacySalt) : null;
        try {
            return EncryptionService.withKms(kms, keyTemplate, tinkWrite, password, salt);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid security.encryption settings: " + e.getMessage(), e);
        }
    }

    /** Direct KMS access for the rewrap job; created on first use, so services without the job never build it. */
    @Bean
    @Lazy
    public DekWrapper dekWrapper(@Value("${security.encryption.fake-kms.enabled:false}") boolean fakeKms) {
        return fakeKms ? new FakeKmsClient() : GcpDekWrapper.withDefaultCredentials();
    }

    private static KmsClient fakeKms() {
        log.warn("Using the in-memory fake KMS: local and test runs only");
        return new FakeKmsClient();
    }

    private static KmsClient gcpKmsClient() {
        try {
            return new GcpKmsClient().withDefaultCredentials();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not create the Cloud KMS client", e);
        }
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value : null;
    }
}
