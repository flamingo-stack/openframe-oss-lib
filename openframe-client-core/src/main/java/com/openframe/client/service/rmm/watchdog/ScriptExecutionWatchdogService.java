package com.openframe.client.service.rmm.watchdog;

import com.openframe.audit.NoAnswerReason;
import com.openframe.client.metrics.ScriptExecutionWatchdogMetrics;
import com.openframe.client.service.auth.AgentAudit;
import com.openframe.data.document.rmm.script.ExecutionFailureReason;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

import static com.openframe.data.document.audit.AuditSystemActor.SCRIPT_EXECUTION_WATCHDOG;

@Service
@RequiredArgsConstructor
@Slf4j
public class ScriptExecutionWatchdogService {

    private final ScriptExecutionRepository scriptExecutionRepository;
    private final ScheduleJobExecutionWatchdogService headerWatchdogService;
    private final ScriptExecutionWatchdogMetrics watchdogMetrics;
    private final ExecutionTimeLimit executionTimeLimit;
    private final AgentAudit agentAudit;

    public void markStuckExecutionsAsFailed() {
        Instant now = Instant.now();

        List<ScriptExecution> stuck = findStuckRunning(now);
        if (stuck.isEmpty()) {
            log.debug("No stuck Execution rows found");
            return;
        }

        log.info("Found {} stuck Execution row(s) — transitioning to FAILED", stuck.size());
        stuck.forEach(row -> markFailing(row, now));
        scriptExecutionRepository.saveAll(stuck);
        stuck.forEach(this::recordExpired);
        watchdogMetrics.recordScriptReaped(stuck);
        log.info("Marked {} Execution row(s) as FAILED", stuck.size());

        headerWatchdogService.finalizeAffectedHeaders(stuck);
    }

    private void recordExpired(ScriptExecution run) {
        long waitedSeconds = executionTimeLimit.secondsWithoutGrace(run.getTimeoutSeconds());
        agentAudit.recordRunExpired(run, SCRIPT_EXECUTION_WATCHDOG, NoAnswerReason.after(waitedSeconds));
    }

    private List<ScriptExecution> findStuckRunning(Instant now) {
        return scriptExecutionRepository
                .findByStatusAndDispatchedAtBeforeAndPackageUpdateRequestIdIsNull(
                        ExecutionStatus.RUNNING, executionTimeLimit.latestDispatchToCheck(now))
                .stream()
                .filter(row -> isStuck(row, now))
                .toList();
    }

    private void markFailing(ScriptExecution row, Instant now) {
        Integer timeoutSeconds = row.getTimeoutSeconds();
        Instant runningSince = row.getStatusChangedAt();
        row.setStatus(ExecutionStatus.FAILED);
        row.setFailureReason(ExecutionFailureReason.NO_AGENT_RESULT);
        row.setStatusChangedAt(now);
        row.setFinishedAt(now);
        row.setTimedOut(Boolean.TRUE);
        row.setError(executionTimeLimit.exceededError(timeoutSeconds));
        log.info("Reaping stuck Execution: executionId={} machineId={} runningSince={} thresholdSeconds={}",
                row.getExecutionId(), row.getMachineId(), runningSince,
                executionTimeLimit.secondsWithGrace(timeoutSeconds));
    }

    // the clock starts when the agent took the batch (the leaf went RUNNING), not at the fire: a batch waits in the
    // delivery engine for a machine that is offline, so dispatchedAt may be long before the agent ever saw it
    private boolean isStuck(ScriptExecution row, Instant now) {
        return executionTimeLimit.isExceeded(row.getStatusChangedAt(), row.getTimeoutSeconds(), now);
    }
}
