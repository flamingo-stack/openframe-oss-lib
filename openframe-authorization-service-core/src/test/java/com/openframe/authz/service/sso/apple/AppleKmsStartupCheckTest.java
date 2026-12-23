package com.openframe.authz.service.sso.apple;

import com.openframe.authz.keys.signing.FakeKmsEcClient;
import com.openframe.authz.keys.signing.KmsEs256Signer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static com.openframe.authz.keys.signing.FakeKmsEcClient.VERSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** Criterion 8 of CU-17tkuw6g459. */
@ExtendWith(OutputCaptureExtension.class)
class AppleKmsStartupCheckTest {

    private final FakeKmsEcClient kms = new FakeKmsEcClient();

    @Test
    void aWorkingKeyIsCheckedWithATestSignatureAndLogsNoError(CapturedOutput output) {
        new AppleKmsStartupCheck(new KmsEs256Signer(kms, VERSION)).run();

        assertThat(kms.versionCalls).hasValue(1);
        assertThat(kms.signCalls).hasValue(1);
        assertThat(output).doesNotContain("ERROR");
    }

    @Test
    void aBrokenKeyLogsAnErrorNamingTheVersionAndDoesNotThrow(CapturedOutput output) {
        kms.state = "DISABLED";

        assertThatCode(() -> new AppleKmsStartupCheck(new KmsEs256Signer(kms, VERSION)).run())
                .doesNotThrowAnyException();
        assertThat(output).contains("ERROR").contains(VERSION);
    }

    @Test
    void aKmsOutageAtStartupLogsAnErrorAndDoesNotThrow(CapturedOutput output) {
        kms.failSign = true;

        assertThatCode(() -> new AppleKmsStartupCheck(new KmsEs256Signer(kms, VERSION)).run())
                .doesNotThrowAnyException();
        assertThat(output).contains("ERROR").contains(VERSION);
    }
}
