package com.openframe.audit;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.model.audit.AuditEntry;
import lombok.experimental.UtilityClass;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.openframe.data.document.audit.AuditAction.EXECUTION_END;
import static com.openframe.data.document.audit.AuditAction.EXECUTION_EXPIRE;
import static com.openframe.data.document.audit.AuditDetailKey.EXECUTION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.EXIT_CODE;
import static com.openframe.data.document.audit.AuditDetailKey.SCRIPT_IDS;

/**
 * Builds audit entries for completed or expired script and command executions.
 */
@UtilityClass
public class ExecutionAuditEntries {

    private final String RUN_CANCELLED = "the run was cancelled";
    private final String RUN_ENDED_WITH_ERROR = "the run ended with an error";

    private record FinishedRun(String id, String tenantId, ExecutionStatus status,
                               ExecutionFailureReason failureReason, Integer exitCode, Map<String, Object> relatedIds) {

        private static FinishedRun of(ScriptExecution run) {
            return new FinishedRun(run.getId(), run.getTenantId(), run.getStatus(), run.getFailureReason(),
                    run.getExitCode(), relatedIds(run));
        }

        private static FinishedRun of(CommandExecution run) {
            return new FinishedRun(run.getId(), run.getTenantId(), run.getStatus(), run.getFailureReason(),
                    run.getExitCode(), Map.of());
        }

        private static Map<String, Object> relatedIds(ScriptExecution run) {
            return run.getPackageName() == null
                    ? Map.of(SCRIPT_IDS.getKey(), List.of(run.getScriptId()))
                    : Map.of(EXECUTION_IDS.getKey(), List.of(run.getExecutionId()));
        }

        private Map<String, Object> details() {
            Map<String, Object> details = new HashMap<>(relatedIds);
            details.put(EXIT_CODE.getKey(), exitCode);
            return details;
        }
    }

    public AuditEntry endOf(ScriptExecution run) {
        return endOf(FinishedRun.of(run));
    }

    public AuditEntry endOf(CommandExecution run) {
        return endOf(FinishedRun.of(run));
    }

    private AuditEntry endOf(FinishedRun run) {
        if (run.status() == ExecutionStatus.SUCCESS) {
            return entryOf(EXECUTION_END, run, AuditOutcome.SUCCESS, null);
        }
        String reason = run.status() == ExecutionStatus.CANCELLED ? RUN_CANCELLED : reasonOf(run.failureReason());
        return entryOf(EXECUTION_END, run, AuditOutcome.FAILURE, reason);
    }

    private String reasonOf(ExecutionFailureReason failureReason) {
        return switch (failureReason) {
            case null -> RUN_ENDED_WITH_ERROR;
            case AGENT_TIMED_OUT -> "the run took longer than its time limit";
            case NO_USER_SESSION -> "no user was signed in on the device";
            case COULD_NOT_LAUNCH -> "the device could not start the run";
            case INTERRUPTED -> "the run was interrupted on the device";
            case SYSTEM_SCRIPT_ERROR -> RUN_ENDED_WITH_ERROR;
            case NO_ACK, NO_AGENT_RESULT, UNKNOWN -> "the run failed";
        };
    }

    private AuditEntry entryOf(AuditAction action, FinishedRun run, AuditOutcome outcome, String reason) {
        return AuditEntry.builder()
                .action(action)
                .outcome(outcome)
                .reason(reason)
                .tenantId(run.tenantId())
                .targetId(run.id())
                .details(run.details())
                .build();
    }

    public AuditEntry failedEndOf(ScriptExecution run, String reason) {
        return entryOf(EXECUTION_END, FinishedRun.of(run), AuditOutcome.FAILURE, reason);
    }

    public AuditEntry refusedEndOf(ScriptExecution run, String reason) {
        return entryOf(EXECUTION_END, FinishedRun.of(run), AuditOutcome.REFUSED, reason);
    }

    public AuditEntry expiryOf(ScriptExecution run, String reason) {
        return expiryOf(FinishedRun.of(run), reason);
    }

    public AuditEntry expiryOf(CommandExecution run, String reason) {
        return expiryOf(FinishedRun.of(run), reason);
    }

    private AuditEntry expiryOf(FinishedRun run, String reason) {
        return entryOf(EXECUTION_EXPIRE, run, AuditOutcome.FAILURE, reason);
    }
}
