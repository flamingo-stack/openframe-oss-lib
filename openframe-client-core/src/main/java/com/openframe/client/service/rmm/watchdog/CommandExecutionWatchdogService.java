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

@Service
@RequiredArgsConstructor
@Slf4j
public class CommandExecutionWatchdogService {

    private final CommandExecutionRepository commandExecutionRepository;
    private final ExecutionTimeLimit executionTimeLimit;
    private final AgentAudit agentAudit;

    public void markStuckExecutionsAsFailed() {
        Instant now = Instant.now();
        List<CommandExecution> stuck = findStuckRunning(now);
        if (stuck.isEmpty()) {
            log.debug("No stuck CommandExecution rows found");
            return;
        }
        stuck.forEach(row -> markFailed(row, now));
        commandExecutionRepository.saveAll(stuck);
        stuck.forEach(this::auditExpired);
        log.info("Marked {} CommandExecution row(s) as FAILED", stuck.size());
    }

    private List<CommandExecution> findStuckRunning(Instant now) {
        Instant dispatchedBefore = executionTimeLimit.latestDispatchToCheck(now);
        return commandExecutionRepository.findByStatusAndDispatchedAtBefore(ExecutionStatus.RUNNING, dispatchedBefore)
                .stream()
                .filter(row -> executionTimeLimit.isExceeded(row.getDispatchedAt(), row.getTimeoutSeconds(), now))
                .toList();
    }

    private void markFailed(CommandExecution row, Instant now) {
        Integer timeoutSeconds = row.getTimeoutSeconds();
        row.setStatus(ExecutionStatus.FAILED);
        row.setFailureReason(ExecutionFailureReason.NO_AGENT_RESULT);
        row.setStatusChangedAt(now);
        row.setFinishedAt(now);
        row.setTimedOut(Boolean.TRUE);
        row.setError(executionTimeLimit.exceededError(timeoutSeconds));
        log.info("Closing stuck CommandExecution: executionId={} machineId={} dispatchedAt={} thresholdSeconds={}",
                row.getExecutionId(), row.getMachineId(), row.getDispatchedAt(),
                executionTimeLimit.secondsWithGrace(timeoutSeconds));
    }

    private void auditExpired(CommandExecution row) {
        String reason = executionTimeLimit.noAnswerReason(row.getTimeoutSeconds());
        agentAudit.recordRunExpired(row, COMMAND_EXECUTION_WATCHDOG, reason);
    }
}
