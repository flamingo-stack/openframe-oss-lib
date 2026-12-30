package com.openframe.client.service.rmm.watchdog;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.repository.rmm.CommandExecutionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

import static com.openframe.data.document.audit.AuditSystemActor.COMMAND_EXECUTION_WATCHDOG;

/**
 * Closes ad-hoc commands that exceed their deadline without a device result
 * and links each expiry to the original dispatch audit event.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CommandExecutionWatchdogService {

    private static final List<ExecutionStatus> AWAITING_RESULT = List.of(ExecutionStatus.QUEUED, ExecutionStatus.RUNNING);

    private final CommandExecutionRepository commandExecutionRepository;
    private final ExecutionTimeLimit executionTimeLimit;
    private final AgentAudit agentAudit;

    public void markStuckExecutionsAsFailed() {
        Instant now = Instant.now();
        Instant dispatchedBefore = executionTimeLimit.latestDispatchToCheck(now);
        commandExecutionRepository.findByStatusInAndDispatchedAtBefore(AWAITING_RESULT, dispatchedBefore)
                .stream()
                .filter(row -> executionTimeLimit.isExceeded(row.getDispatchedAt(), row.getTimeoutSeconds(), now))
                .forEach(row -> expire(row, now));
    }

    private void expire(CommandExecution row, Instant now) {
        Integer timeoutSeconds = row.getTimeoutSeconds();
        String error = executionTimeLimit.exceededError(timeoutSeconds);
        if (commandExecutionRepository.expireWithoutAgentResult(row.getId(), now, error) == 0) {
            return;
        }

        row.setStatus(ExecutionStatus.FAILED);
        row.setFailureReason(ExecutionFailureReason.NO_AGENT_RESULT);
        row.setStatusChangedAt(now);
        row.setFinishedAt(now);
        row.setTimedOut(Boolean.TRUE);
        row.setError(error);
        auditExpired(row);
        log.info("Closing stuck CommandExecution: executionId={} machineId={} dispatchedAt={} thresholdSeconds={}",
                row.getExecutionId(), row.getMachineId(), row.getDispatchedAt(),
                executionTimeLimit.secondsWithGrace(timeoutSeconds));
    }

    private void auditExpired(CommandExecution row) {
        String reason = executionTimeLimit.noAnswerReason(row.getTimeoutSeconds());
        agentAudit.recordRunExpired(row, COMMAND_EXECUTION_WATCHDOG, reason);
    }
}
