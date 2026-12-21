package com.openframe.authz.service.sso.apple;

import com.openframe.authz.config.oidc.AppleSSOProperties;
import com.openframe.authz.keys.signing.FakeKmsEcClient;
import com.openframe.authz.keys.signing.KmsEs256Signer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;

import java.time.Duration;

import static com.openframe.authz.keys.signing.FakeKmsEcClient.VERSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** CU-17tkuw6g459 PIT follow-up: criteria 7 and 8 at the edges (a blank key version, the check on ready). */
@ExtendWith(OutputCaptureExtension.class)
class AppleKmsConfigurationFollowUpTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(AppleProperties.class, AppleKmsConfiguration.class);

    @Configuration
    @EnableConfigurationProperties(AppleSSOProperties.class)
    static class AppleProperties {
    }

    @Test
    void aBlankKeyVersionIsLikeNoneTheServiceStartsWithoutASignerAndLogsAnError(CapturedOutput output) {
        runner.withPropertyValues("openframe.sso.apple.kms.enabled=true", "openframe.sso.apple.kms.key-version=   ")
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(KmsEs256Signer.class);
                    assertThat(output).contains("ERROR").contains("openframe.sso.apple.kms.key-version is not set");
                });
    }

    // Review CU-17tkuw6g459 #8: the value is never parsed as SpEL, so no value can stop the context
    @Test
    void aKeyVersionWithAQuoteStillStartsTheService() {
        runner.withPropertyValues("openframe.sso.apple.kms.enabled=true", "openframe.sso.apple.kms.key-version=it's")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(KmsEs256Signer.class));
    }

    @Test
    void aSetKeyVersionLogsNoMissingKeyVersionError(CapturedOutput output) {
        runner.withPropertyValues("openframe.sso.apple.kms.enabled=true", "openframe.sso.apple.kms.key-version=" + VERSION)
                .run(context -> assertThat(output).doesNotContain("is not set"));
    }

    @Test
    void onReadyTheKeyIsCheckedInTheBackground() {
        FakeKmsEcClient kms = new FakeKmsEcClient();
        GenericApplicationContext context = new GenericApplicationContext();
        context.registerBean(KmsEs256Signer.class, () -> new KmsEs256Signer(kms, VERSION));
        context.refresh();
        try {
            new AppleKmsConfiguration().checkKeyInBackground(
                    new ApplicationReadyEvent(new SpringApplication(), new String[0], context, Duration.ZERO));

            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(kms.signCalls).hasValue(1));
        } finally {
            context.close();
        }
    }
}
