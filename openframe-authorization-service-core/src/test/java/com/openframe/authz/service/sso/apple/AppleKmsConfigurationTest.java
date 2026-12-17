package com.openframe.authz.service.sso.apple;

import com.openframe.authz.config.oidc.AppleSSOProperties;
import com.openframe.authz.keys.signing.KmsEs256Signer;
import com.openframe.authz.keys.signing.KmsSigningClient;
import com.openframe.authz.keys.signing.SigningConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;

import static com.openframe.authz.keys.signing.FakeKmsEcClient.VERSION;
import static org.assertj.core.api.Assertions.assertThat;

/** Criteria 2, 4, 6 and 7 of CU-17tkuw6g459. */
@ExtendWith(OutputCaptureExtension.class)
class AppleKmsConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(AppleProperties.class, SigningConfiguration.class, AppleKmsConfiguration.class);

    @Configuration
    @EnableConfigurationProperties(AppleSSOProperties.class)
    static class AppleProperties {
    }

    @Test
    void withTheFlagOffThereIsNoKmsSigner() {
        runner.withPropertyValues("openframe.sso.apple.kms.key-version=" + VERSION)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(KmsEs256Signer.class));
    }

    @Test
    void withTheFlagOnTheAppleSignerIsNotAKmsSigningClientForTenantTokens() {
        runner.withPropertyValues("openframe.sso.apple.kms.enabled=true", "openframe.sso.apple.kms.key-version=" + VERSION)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(KmsEs256Signer.class);
                    assertThat(context).doesNotHaveBean(KmsSigningClient.class);
                    assertThat(context.getBean(KmsEs256Signer.class).versionName()).isEqualTo(VERSION);
                });
    }

    @Test
    void withTheFlagOnAndNoKeyVersionTheServiceStartsAndLogsAnError(CapturedOutput output) {
        runner.withPropertyValues("openframe.sso.apple.kms.enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(KmsEs256Signer.class);
                    assertThat(output).contains("ERROR").contains("openframe.sso.apple.kms.key-version");
                });
    }

    @Test
    void withTheFlagOnAPrivateKeyStillConfiguredIsWarnedAbout(CapturedOutput output) {
        runner.withPropertyValues("openframe.sso.apple.kms.enabled=true", "openframe.sso.apple.kms.key-version=" + VERSION,
                        "openframe.sso.apple.default-client-secret=-----BEGIN PRIVATE KEY-----x-----END PRIVATE KEY-----")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(output).contains("WARN").contains("openframe.sso.apple.default-client-secret");
                });
    }

    @Test
    void withTheFlagOnAndNoPrivateKeyThereIsNoWarning(CapturedOutput output) {
        runner.withPropertyValues("openframe.sso.apple.kms.enabled=true", "openframe.sso.apple.kms.key-version=" + VERSION)
                .run(context -> assertThat(output).doesNotContain("openframe.sso.apple.default-client-secret"));
    }
}
