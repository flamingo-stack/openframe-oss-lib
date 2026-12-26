package com.openframe.client.service.rmm;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.nats.rmm.model.ScriptExecutionAcknowledgeMessage;
import com.openframe.data.repository.rmm.CommandExecutionRepository;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.delivery.track.DeliveryTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

import static org.springframework.util.StringUtils.hasText;

/** Records agent acknowledgments for native commands and scripts. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ScriptExecutionAcknowledgeService {

    private final ScriptExecutionRepository scriptExecutionRepository;
    private final DeliveryTracker deliveryTracker;
    private final CommandExecutionRepository commandExecutionRepository;

    public void acknowledge(ScriptExecutionAcknowledgeMessage ack) {
        if (isIncomplete(ack)) {
            log.warn("Execution ack missing ids: executionId={} machineId={} scriptIds={} — ignoring",
                    ack.getExecutionId(), ack.getMachineId(), ack.getScriptIds());
            return;
        }

        if (ack.getScriptIds().isEmpty()) {
            long updated = commandExecutionRepository.acknowledgeQueuedCommand(
                    ack.getMachineId(), ack.getExecutionId(), Instant.now());
            log.debug("Command acknowledgment: executionId={} machineId={} updated={}",
                    ack.getExecutionId(), ack.getMachineId(), updated);
            return;
        }

        // the agent has the batch: the engine row closes first, so a crash before the leaves move leaves a DONE row
        // the retry sweep reads, never an open row the engine re-publishes to an agent that already ran the batch
        deliveryTracker.done(DeliveryType.SCRIPT_SCHEDULE, ack.getExecutionId(), ack.getMachineId());

        List<ScriptExecution> leaves = scriptExecutionRepository.findByMachineIdAndExecutionIdAndScriptIdIn(
                ack.getMachineId(), ack.getExecutionId(), ack.getScriptIds());
        if (leaves.isEmpty()) {
            log.warn("Execution ack: no leaf for executionId={} machineId={} scriptIds={}",
                    ack.getExecutionId(), ack.getMachineId(), ack.getScriptIds());
            return;
        }

        List<ScriptExecution> queued = leaves.stream()
                .filter(row -> row.getStatus() == ExecutionStatus.QUEUED)
                .toList();
        if (queued.isEmpty()) {
            log.debug("Execution ack: no QUEUED leaf to flip (already acked/resolved) executionId={} machineId={} scriptIds={}",
                    ack.getExecutionId(), ack.getMachineId(), ack.getScriptIds());
            return;
        }

        Instant now = Instant.now();
        queued.forEach(row -> flipToRunning(row, now));
        scriptExecutionRepository.saveAll(queued);
        log.info("Execution ack: QUEUED→RUNNING for {} leaf(s) executionId={} machineId={} scriptIds={}",
                queued.size(), ack.getExecutionId(), ack.getMachineId(), ack.getScriptIds());
    }

    private boolean isIncomplete(ScriptExecutionAcknowledgeMessage ack) {
        return !hasText(ack.getExecutionId()) || !hasText(ack.getMachineId()) || ack.getScriptIds() == null
                || (ack.getScriptIds().isEmpty() && hasText(ack.getScheduleId()));
    }

    private void flipToRunning(ScriptExecution row, Instant now) {
        row.setStatus(ExecutionStatus.RUNNING);
        row.setStatusChangedAt(now);
    }
}
