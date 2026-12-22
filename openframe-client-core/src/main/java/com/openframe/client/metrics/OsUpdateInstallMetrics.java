package com.openframe.client.metrics;

import com.openframe.client.service.rmm.osupdate.OsUpdateInstallOutcome;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.nats.rmm.model.OsUpdateInstallResultMessage;
import com.openframe.data.nats.rmm.model.OsUpdateRestartStatusMessage;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntSupplier;

// Tenant, machine, policy and update ids are never tags: every tenant's client service is its own scrape target.
@Component
@RequiredArgsConstructor
public class OsUpdateInstallMetrics {

    private static final String INSTALL_RESULT_COUNTER = "openframe.rmm.os_update.install.result";
    private static final String UPDATES_SENT_COUNTER = "openframe.rmm.os_update.auto_update.updates_sent";
    private static final String JOB_TIMER = "openframe.rmm.os_update.job.duration";
    private static final String MESSAGE_FAILED_COUNTER = "openframe.rmm.os_update.message.failed";
    private static final String RESTART_STATUS_COUNTER = "openframe.rmm.os_update.restart.status";
    private static final String OUTCOME_HANDED_OVER_COUNTER = "openframe.rmm.os_update.outcome.handed_over";

    private static final String TAG_OUTCOME = "outcome";
    private static final String TAG_REASON = "reason";
    private static final String TAG_REINSTALL = "reinstall";
    // WARNING: not "job": Prometheus sets that label itself and would rename ours to exported_job.
    private static final String TAG_TASK = "task";
    private static final String TAG_MESSAGE = "message";
    private static final String TAG_EXCEPTION = "exception";
    private static final String TAG_STATE = "state";
    private static final String TAG_RESULT = "result";

    private static final String ROLLED_BACK = "rolled_back";
    private static final String NO_ANSWER = "no_answer";
    private static final String NONE = "none";
    private static final String OTHER = "other";
    private static final String EXCLUDED = "excluded";
    private static final String WINDOWS_ERROR = "windows_error";
    private static final String OK = "ok";
    private static final String ERROR = "error";
    private static final String SUCCESS = "success";
    private static final String FAILURE = "failure";

    private static final String WINDOWS_ERROR_CODE_PREFIX = "0x";
    private static final String EXCLUSION_ERROR_CODE_PREFIX = "EXCLUDED_";
    // The agent's own codes (os_updates/install of the client).
    private static final Set<String> AGENT_ERROR_CODES = Set.of(
            "NOT_DOWNLOADED", "NOT_MANAGEABLE", "WINDOWS_UPDATE_HUNG", "INVALID_IDENTIFIER", "NOT_ATTEMPTED",
            "NOT_OFFERED", "HIDDEN", "RESTART_FIRST", "WINDOW_PASSED", "ANSWER_TIMEOUT",
            OsUpdateInstallResultMessage.DEVICE_CLOCK_WRONG);

    private final MeterRegistry meterRegistry;

    // errorCode null = the device gave none.
    public void recordInstallResult(OsUpdateInstallResultMessage.Outcome outcome, String errorCode) {
        recordInstallResult(tagValue(outcome), toReason(errorCode));
    }

    // Windows rolled the update back during the restart its install asked for.
    public void recordRolledBack() {
        recordInstallResult(ROLLED_BACK, NONE);
    }

    // The device never answered the install command.
    public void recordNoAnswer() {
        recordInstallResult(NO_ANSWER, NONE);
    }

    // sent: the updates a policy sent, as they were before. One with installedAt was installed already and Windows
    // offers it again: a device that repeats it is reinstalled at every run.
    public void recordSentByPolicy(List<OsUpdateOnDevice> sent) {
        for (OsUpdateOnDevice osUpdateOnDevice : sent) {
            boolean reinstall = osUpdateOnDevice.getInstalledAt() != null;
            meterRegistry.counter(UPDATES_SENT_COUNTER, TAG_REINSTALL, String.valueOf(reinstall)).increment();
        }
    }

    public int timeJob(OsUpdateJob job, IntSupplier body) {
        Timer.Sample jobStarted = Timer.start(meterRegistry);
        String outcome = ERROR;
        try {
            int handledCount = body.getAsInt();
            outcome = OK;
            return handledCount;
        } finally {
            jobStarted.stop(meterRegistry.timer(JOB_TIMER, TAG_TASK, tagValue(job), TAG_OUTCOME, outcome));
        }
    }

    // One per delivery attempt: a message that keeps failing is counted on every redelivery.
    public void recordMessageFailed(OsUpdateDeviceMessage message, Exception failure) {
        String exception = failure.getClass().getSimpleName();
        meterRegistry.counter(MESSAGE_FAILED_COUNTER, TAG_MESSAGE, tagValue(message), TAG_EXCEPTION, exception)
                .increment();
    }

    public void recordRestartStatus(OsUpdateRestartStatusMessage.State state) {
        meterRegistry.counter(RESTART_STATUS_COUNTER, TAG_STATE, tagValue(state)).increment();
    }

    public void recordOutcomeHandedOver(OsUpdateInstallOutcome.Outcome outcome) {
        recordHandedOver(outcome, SUCCESS);
    }

    // The outcome is told once: the incident of this failure is never opened, or never closed.
    public void recordOutcomeLost(OsUpdateInstallOutcome.Outcome outcome) {
        recordHandedOver(outcome, FAILURE);
    }

    private void recordHandedOver(OsUpdateInstallOutcome.Outcome outcome, String result) {
        meterRegistry.counter(OUTCOME_HANDED_OVER_COUNTER, TAG_OUTCOME, tagValue(outcome), TAG_RESULT, result)
                .increment();
    }

    private void recordInstallResult(String outcome, String reason) {
        meterRegistry.counter(INSTALL_RESULT_COUNTER, TAG_OUTCOME, outcome, TAG_REASON, reason).increment();
    }

    // WARNING: never the code itself: Windows has thousands of them, each would be a series of its own.
    private static String toReason(String errorCode) {
        if (errorCode == null) {
            return NONE;
        }
        if (errorCode.startsWith(WINDOWS_ERROR_CODE_PREFIX)) {
            return WINDOWS_ERROR;
        }
        if (errorCode.startsWith(EXCLUSION_ERROR_CODE_PREFIX)) {
            return EXCLUDED;
        }
        return AGENT_ERROR_CODES.contains(errorCode) ? errorCode.toLowerCase(Locale.ROOT) : OTHER;
    }

    private static String tagValue(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
