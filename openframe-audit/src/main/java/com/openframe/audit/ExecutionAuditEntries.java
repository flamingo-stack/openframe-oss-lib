package com.openframe.audit;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.model.audit.AuditEntry;

import java.util.Map;

import static com.openframe.data.document.audit.AuditAction.EXECUTION_END;
import static com.openframe.data.document.audit.AuditAction.EXECUTION_EXPIRE;
import static com.openframe.data.document.audit.AuditDetailKey.EXIT_CODE;

public final class ExecutionAuditEntries {

    private static final String RUN_ENDED_WITH_ERROR = "the run ended with an error";
    private static final String RUN_FAILED = "the run failed";

    private ExecutionAuditEntries() {
    }

    private record FinishedRun(String id, String executionId, String machineId, String tenantId,
                               ExecutionStatus status, ExecutionFailureReason failureReason, Integer exitCode) {

        private static FinishedRun of(ScriptExecution run) {
            return new FinishedRun(run.getId(), run.getExecutionId(), run.getMachineId(), run.getTenantId(),
                    run.getStatus(), run.getFailureReason(), run.getExitCode());
        }

        private static FinishedRun of(CommandExecution run) {
            return new FinishedRun(run.getId(), run.getExecutionId(), run.getMachineId(), run.getTenantId(),
                    run.getStatus(), run.getFailureReason(), run.getExitCode());
        }
    }

    public static AuditEntry endOf(ScriptExecution run) {
        return endOf(FinishedRun.of(run));
    }

    public static AuditEntry endOf(CommandExecution run) {
        return endOf(FinishedRun.of(run));
    }

    private static AuditEntry endOf(FinishedRun run) {
        return run.status() == ExecutionStatus.SUCCESS
                ? entryOf(EXECUTION_END, run, AuditOutcome.SUCCESS, null)
                : entryOf(EXECUTION_END, run, AuditOutcome.FAILURE, reasonOf(run));
    }

    private static String reasonOf(FinishedRun run) {
        return switch (run.failureReason()) {
            case null -> run.exitCode() == null ? RUN_FAILED : RUN_ENDED_WITH_ERROR;
            case NO_ACK -> "the device did not confirm that it received the run";
            case NO_AGENT_RESULT -> "the device sent no result";
            case AGENT_TIMED_OUT -> "the run took longer than its time limit";
            case NO_USER_SESSION -> "no user was signed in on the device";
            case COULD_NOT_LAUNCH -> "the device could not start the run";
            case INTERRUPTED -> "the run was interrupted on the device";
            case SYSTEM_SCRIPT_ERROR -> RUN_ENDED_WITH_ERROR;
            case UNKNOWN -> RUN_FAILED;
        };
    }

    private static AuditEntry entryOf(AuditAction action, FinishedRun run, AuditOutcome outcome, String reason) {
        Integer exitCode = run.exitCode();
        return AuditEntry.builder()
                .action(action)
                .outcome(outcome)
                .reason(reason)
                .tenantId(run.tenantId())
                .targetId(run.id())
                .targetName(run.executionId())
                .deviceId(run.machineId())
                .details(exitCode == null ? null : Map.of(EXIT_CODE.getKey(), exitCode))
                .build();
    }

    public static AuditEntry failedEndOf(ScriptExecution run, String reason) {
        return entryOf(EXECUTION_END, FinishedRun.of(run), AuditOutcome.FAILURE, reason);
    }

    public static AuditEntry refusedEndOf(ScriptExecution run, String reason) {
        return entryOf(EXECUTION_END, FinishedRun.of(run), AuditOutcome.REFUSED, reason);
    }

    public static AuditEntry expiryOf(ScriptExecution run, String reason) {
        return expiryOf(FinishedRun.of(run), reason);
    }

    public static AuditEntry expiryOf(CommandExecution run, String reason) {
        return expiryOf(FinishedRun.of(run), reason);
    }

    private static AuditEntry expiryOf(FinishedRun run, String reason) {
        return entryOf(EXECUTION_EXPIRE, run, AuditOutcome.FAILURE, reason);
    }
}
