package com.openframe.client.metrics;

import com.openframe.data.nats.rmm.model.OsUpdateInstallResultMessage;
import com.openframe.data.nats.rmm.model.OsUpdateRestartStatusMessage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OsUpdateInstallMetricsTest {

    private static final String INSTALL_RESULT_COUNTER = "openframe.rmm.os_update.install.result";
    private static final String JOB_TIMER = "openframe.rmm.os_update.job.duration";
    private static final String RESTART_STATUS_COUNTER = "openframe.rmm.os_update.restart.status";

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OsUpdateInstallMetrics metrics = new OsUpdateInstallMetrics(registry);

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "null, none",
            "0x80070002, windows_error",
            "0x800F0922, windows_error",
            "EXCLUDED_DRIVER, excluded",
            "RESTART_FIRST, restart_first",
            "DEVICE_CLOCK_WRONG, device_clock_wrong",
            "WINDOWS_UPDATE_HUNG, windows_update_hung",
            "A_CODE_OF_A_NEWER_AGENT, other"})
    void recordInstallResult_anyErrorCode_oneOfTheKnownReasons(String errorCode, String reason) {
        // execution
        metrics.recordInstallResult(OsUpdateInstallResultMessage.Outcome.FAILED, errorCode);

        // verifications
        assertThat(registry.get(INSTALL_RESULT_COUNTER).tags("outcome", "failed", "reason", reason).counter().count())
                .isEqualTo(1);
    }

    @Test
    void timeJob_bodyReturns_itsCountReturnedAndTimedAsOk() {
        // execution
        int handledCount = metrics.timeJob(OsUpdateJob.AUTO_UPDATE, () -> 7);

        // verifications
        assertThat(handledCount).isEqualTo(7);
        assertThat(registry.get(JOB_TIMER).tags("task", "auto_update", "outcome", "ok").timer().count()).isEqualTo(1);
    }

    @Test
    void timeJob_bodyThrows_thrownOnAndTimedAsError() {
        // setup
        IllegalStateException failure = new IllegalStateException("mongo away");

        // execution + verifications
        assertThatThrownBy(() -> metrics.timeJob(OsUpdateJob.CLOSE_UNANSWERED, () -> {
            throw failure;
        })).isSameAs(failure);
        assertThat(registry.get(JOB_TIMER).tags("task", "close_unanswered", "outcome", "error").timer().count())
                .isEqualTo(1);
    }

    @Test
    void recordRestartStatus_state_countedByIt() {
        // execution
        metrics.recordRestartStatus(OsUpdateRestartStatusMessage.State.RESTART_NOW);

        // verifications
        assertThat(registry.get(RESTART_STATUS_COUNTER).tag("state", "restart_now").counter().count()).isEqualTo(1);
    }
}
