package com.openframe.authz.keys.signing;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Criteria 2 and 11 of CU-86afmtvhg. */
class SigningConfigurationTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(SigningConfiguration.class);

    @Test
    void theKeyNameIsTheTemplateWithTheTenantId() {
        SigningKeyTemplate template = new SigningKeyTemplate("projects/p/locations/l/keyRings/r/cryptoKeys/{tenantId}");

        assertThat(template.keyName("acme")).isEqualTo("projects/p/locations/l/keyRings/r/cryptoKeys/acme");
    }

    @Test
    void aTemplateWithoutTheTenantPlaceholderOrBlankIsRefused() {
        assertThatThrownBy(() -> new SigningKeyTemplate("projects/p/locations/l/keyRings/r/cryptoKeys/shared"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SigningKeyTemplate(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SigningKeyTemplate(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void withTheSwitchOnTheServiceDoesNotStartWithoutATemplate() {
        runner.withPropertyValues("security.signing.kms.enabled=true")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void withTheSwitchOnTheServiceDoesNotStartWithATemplateWithoutTenantId() {
        runner.withPropertyValues("security.signing.kms.enabled=true",
                        "security.signing.kms-key-template=projects/p/locations/l/keyRings/r/cryptoKeys/shared")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void withTheSwitchOnAndAValidTemplateThereIsAKmsClient() {
        runner.withPropertyValues("security.signing.kms.enabled=true",
                        "security.signing.kms-key-template=projects/p/locations/l/keyRings/r/cryptoKeys/{tenantId}")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(KmsSigningClient.class));
    }

    @Test
    void withTheSwitchOffButATemplateSetAKmsClientStaysForKeysOtherPodsActivated() {
        runner.withPropertyValues("security.signing.kms-key-template=projects/p/locations/l/keyRings/r/cryptoKeys/{tenantId}")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(KmsSigningClient.class);
                    assertThat(context.getBean(SigningProperties.class).getKms().isEnabled()).isFalse();
                });
    }

    @Test
    void withTheSwitchOffAnInvalidTemplateStillStopsTheService() {
        runner.withPropertyValues("security.signing.kms-key-template=projects/p/locations/l/keyRings/r/cryptoKeys/shared")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void withTheSwitchOffThereIsNoKmsClientAndNoTemplateIsNeeded() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(KmsSigningClient.class);
            SigningProperties props = context.getBean(SigningProperties.class);
            assertThat(props.getKms().isEnabled()).isFalse();
            assertThat(props.getKms().getTimeout()).isEqualTo(Duration.ofSeconds(3));
            assertThat(props.getPublishLead()).isEqualTo(Duration.ofMinutes(2));
            assertThat(props.getRetiredKeyGrace()).isEqualTo(Duration.ofMinutes(20));
            assertThat(props.getRotationPeriod()).isEqualTo(Duration.ofDays(90));
        });
    }
}
