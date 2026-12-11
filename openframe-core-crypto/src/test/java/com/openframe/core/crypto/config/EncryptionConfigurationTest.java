package com.openframe.core.crypto.config;

import com.google.crypto.tink.Aead;
import com.google.crypto.tink.KmsClient;
import com.openframe.core.crypto.kms.FakeKmsClient;
import com.openframe.core.crypto.service.DekWrapper;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.core.crypto.service.GcpDekWrapper;
import com.openframe.core.crypto.service.SecretPurpose;
import com.openframe.core.exception.EncryptionException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

class EncryptionConfigurationTest {

    private static final String TEMPLATE = "projects/p/locations/global/keyRings/r/cryptoKeys/tenant-{tenantId}";
    private static final String PASSWORD = "0123456789abcdef0123456789abcdef";
    private static final String SALT = "0123456789abcdef";
    private static final EncryptionContext CONTEXT = EncryptionContext.forTenant("acme", SecretPurpose.SSO_CLIENT_SECRET);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EncryptionConfiguration.class);

    /** A KMS bean standing in for Cloud KMS; records which keys the service asked for. */
    private static final class RecordingKms extends FakeKmsClient {
        final List<String> requestedUris = new ArrayList<>();

        @Override
        public Aead getAead(String keyUri) throws GeneralSecurityException {
            requestedUris.add(keyUri);
            return super.getAead(keyUri);
        }
    }

    @Test
    void shouldUseTheKmsClientWithTheTenantKeyFromTheTemplate() {
        RecordingKms kms = new RecordingKms();
        runner.withBean(KmsClient.class, () -> kms)
                .withPropertyValues(
                        "security.encryption.kms-key-template=" + TEMPLATE,
                        "security.encryption.tink-write.enabled=true",
                        "security.encryption.required=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    EncryptionService service = context.getBean(EncryptionService.class);
                    String encrypted = service.encrypt("secret", CONTEXT);
                    assertThat(encrypted).startsWith(EncryptionService.ENVELOPE_PREFIX);
                    assertThat(service.decrypt(encrypted, CONTEXT)).isEqualTo("secret");
                    assertThat(kms.requestedUris)
                            .containsOnly("gcp-kms://projects/p/locations/global/keyRings/r/cryptoKeys/tenant-acme");
                });
    }

    @Test
    void shouldFailStartupWhenRequiredAndNoTemplate() {
        runner.withPropertyValues(
                        "security.encryption.required=true",
                        "security.encryption.password=" + PASSWORD,
                        "security.encryption.salt=" + SALT)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasStackTraceContaining("kms-key-template"));
    }

    @Test
    void shouldFailStartupWhenTheTemplateHasNoTenantPlaceholder() {
        runner.withBean(KmsClient.class, FakeKmsClient::new)
                .withPropertyValues(
                        "security.encryption.kms-key-template=projects/p/locations/global/keyRings/r/cryptoKeys/one",
                        "security.encryption.tink-write.enabled=true",
                        "security.encryption.required=true")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasStackTraceContaining("{tenantId}"));
    }

    @Test
    void shouldUseTheFakeKmsWhenExplicitlyEnabledAndNotRequired() {
        runner.withPropertyValues(
                        "security.encryption.kms-key-template=fake-kms://tenant-{tenantId}",
                        "security.encryption.fake-kms.enabled=true",
                        "security.encryption.tink-write.enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    EncryptionService service = context.getBean(EncryptionService.class);
                    String encrypted = service.encrypt("secret", CONTEXT);
                    assertThat(encrypted).startsWith(EncryptionService.ENVELOPE_PREFIX);
                    assertThat(service.decrypt(encrypted, CONTEXT)).isEqualTo("secret");
                });
    }

    @Test
    void theRewrapJobGetsTheFakeKmsWhenItIsEnabled() {
        runner.withPropertyValues(
                        "security.encryption.kms-key-template=fake-kms://tenant-{tenantId}",
                        "security.encryption.fake-kms.enabled=true",
                        "security.encryption.tink-write.enabled=true")
                .run(context -> assertThat(context.getBean("dekWrapper", DekWrapper.class))
                        .isInstanceOf(FakeKmsClient.class));
    }

    @Test
    void theRewrapJobGetsCloudKmsWhenTheFakeIsOff() {
        runner.withBean(KmsClient.class, RecordingKms::new)
                .withPropertyValues(
                        "security.encryption.kms-key-template=" + TEMPLATE,
                        "security.encryption.tink-write.enabled=true")
                .run(context -> {
                    // without Google credentials on the machine the Cloud KMS client cannot be built
                    Throwable failure = catchThrowable(() -> assertThat(context.getBean("dekWrapper", DekWrapper.class))
                            .isInstanceOf(GcpDekWrapper.class));
                    if (failure != null) {
                        assertThat(failure).hasStackTraceContaining("Cloud KMS client for data key rewrap");
                    }
                });
    }

    @Test
    void shouldRefuseTheFakeKmsWhenRequired() {
        runner.withPropertyValues(
                        "security.encryption.kms-key-template=fake-kms://tenant-{tenantId}",
                        "security.encryption.fake-kms.enabled=true",
                        "security.encryption.tink-write.enabled=true",
                        "security.encryption.required=true")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasStackTraceContaining("fake-kms"));
    }

    @Test
    void shouldKeepLegacyModeWhenNotRequiredAndNoTemplate() {
        runner.withPropertyValues(
                        "security.encryption.password=" + PASSWORD,
                        "security.encryption.salt=" + SALT)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    EncryptionService service = context.getBean(EncryptionService.class);
                    assertThat(service.isLegacy(service.encrypt("secret", CONTEXT))).isTrue();
                    assertThat(service.writesTink()).isFalse();
                });
    }

    @Test
    void shouldWriteLegacyWhileTinkWriteIsOff() {
        runner.withBean(KmsClient.class, FakeKmsClient::new)
                .withPropertyValues(
                        "security.encryption.kms-key-template=" + TEMPLATE,
                        "security.encryption.password=" + PASSWORD,
                        "security.encryption.salt=" + SALT,
                        "security.encryption.required=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    EncryptionService service = context.getBean(EncryptionService.class);
                    assertThat(service.isLegacy(service.encrypt("secret", CONTEXT))).isTrue();
                });
    }

    @Test
    void shouldRefuseTinkWriteWithoutTemplate() {
        runner.withPropertyValues(
                        "security.encryption.tink-write.enabled=true",
                        "security.encryption.password=" + PASSWORD,
                        "security.encryption.salt=" + SALT)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasStackTraceContaining("kms-key-template"));
    }

    @Test
    void legacyReadOffRefusesLegacyValuesButReadsEnvelopes() {
        runner.withBean(KmsClient.class, FakeKmsClient::new)
                .withPropertyValues(
                        "security.encryption.kms-key-template=" + TEMPLATE,
                        "security.encryption.tink-write.enabled=true",
                        "security.encryption.legacy-read.enabled=false",
                        "security.encryption.password=" + PASSWORD,
                        "security.encryption.salt=" + SALT)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    EncryptionService service = context.getBean(EncryptionService.class);
                    String legacyValue = new EncryptionService(PASSWORD, SALT).encrypt("secret", CONTEXT);
                    assertThat(service.decrypt(service.encrypt("secret", CONTEXT), CONTEXT)).isEqualTo("secret");
                    assertThatThrownBy(() -> service.decrypt(legacyValue, CONTEXT))
                            .isInstanceOf(EncryptionException.class);
                });
    }

    @Test
    void legacyReadOffWithTinkWriteOffFailsAtStartup() {
        runner.withBean(KmsClient.class, FakeKmsClient::new)
                .withPropertyValues(
                        "security.encryption.kms-key-template=" + TEMPLATE,
                        "security.encryption.legacy-read.enabled=false",
                        "security.encryption.password=" + PASSWORD,
                        "security.encryption.salt=" + SALT)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasStackTraceContaining("legacy-read"));
    }

    @Test
    void ignoresTheRemovedKeysetProperties() {
        runner.withPropertyValues(
                        "security.encryption.keyset=anything",
                        "security.encryption.kms-key-uri=gcp-kms://projects/p/locations/l/keyRings/r/cryptoKeys/k",
                        "security.encryption.password=" + PASSWORD,
                        "security.encryption.salt=" + SALT)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(EncryptionService.class).writesTink()).isFalse();
                });
    }
}
