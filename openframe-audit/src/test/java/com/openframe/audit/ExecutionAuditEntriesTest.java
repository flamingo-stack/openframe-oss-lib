package com.openframe.audit;

import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.model.audit.AuditEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionAuditEntriesTest {

    private static final int EXIT_CODE = 3;

    @ParameterizedTest
    @CsvSource({
            "AGENT_TIMED_OUT, the run took longer than its time limit",
            "NO_USER_SESSION, no user was signed in on the device",
            "COULD_NOT_LAUNCH, the device could not start the run",
            "INTERRUPTED, the run was interrupted on the device",
            "SYSTEM_SCRIPT_ERROR, the run ended with an error",
            "UNKNOWN, the run failed"
    })
    void endOf_failedRun_storedAsAFailureWithTheReasonOfItsKind(ExecutionFailureReason failureReason, String reason) {
        // setup
        CommandExecution run = CommandExecution.builder()
                .status(ExecutionStatus.FAILED)
                .failureReason(failureReason)
                .build();

        // execution
        AuditEntry entry = ExecutionAuditEntries.endOf(run);

        // verifications
        assertThat(entry)
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(AuditOutcome.FAILURE, reason);
    }

    @Test
    void endOf_failedWithOnlyAnExitCode_endedWithAnError() {
        // setup
        CommandExecution run = CommandExecution.builder()
                .status(ExecutionStatus.FAILED)
                .exitCode(EXIT_CODE)
                .build();

        // execution
        AuditEntry entry = ExecutionAuditEntries.endOf(run);

        // verifications
        assertThat(entry)
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason, AuditEntry::plainDetails)
                .containsExactly(AuditOutcome.FAILURE, "the run ended with an error", Map.of("exitCode", EXIT_CODE));
    }

    @Test
    void endOf_cancelledRun_recordsCancellationReason() {
        CommandExecution run = CommandExecution.builder()
                .status(ExecutionStatus.CANCELLED)
                .build();

        AuditEntry entry = ExecutionAuditEntries.endOf(run);

        assertThat(entry.getReason()).isEqualTo("the run was cancelled");
    }

    @Test
    void endOf_packageRun_storesItsRunNotTheScriptBehindIt() {
        // setup
        ScriptExecution run = ScriptExecution.builder()
                .status(ExecutionStatus.SUCCESS)
                .executionId("execution-1")
                .scriptId("install-script")
                .packageName("firefox")
                .build();

        // execution
        AuditEntry entry = ExecutionAuditEntries.endOf(run);

        // verifications
        assertThat(entry)
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason, AuditEntry::plainDetails)
                .containsExactly(AuditOutcome.SUCCESS, null, Map.of("executionIds", List.of("execution-1")));
    }
}
