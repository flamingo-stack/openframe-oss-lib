package com.openframe.api.service.rmm.command;

import com.openframe.api.dto.command.BatchRunCommandInput;
import com.openframe.api.dto.command.CancelExecutionInput;
import com.openframe.api.dto.command.RunCommandInput;
import com.openframe.api.dto.rmm.DispatchResponse;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.TestRunPolicy;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.nats.rmm.model.CancelMessage;
import com.openframe.data.nats.rmm.model.CommandMessage;
import com.openframe.data.nats.rmm.publisher.CommandNatsPublisher;
import com.openframe.data.repository.rmm.CommandExecutionRepository;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

import static com.openframe.data.document.audit.AuditAction.COMMAND_RUN;
import static com.openframe.data.document.audit.AuditDetailKey.COMMAND;
import static com.openframe.data.document.audit.AuditDetailKey.EXECUTION_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.MACHINE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.PRIVILEGE_LEVEL;
import static com.openframe.data.document.audit.AuditDetailKey.SHELL;

@Slf4j
@Service
@ConditionalOnProperty("spring.cloud.stream.enabled")
@RequiredArgsConstructor
public class CommandDispatchService {

    private final CommandNatsPublisher commandNatsPublisher;
    private final DeviceService deviceService;
    private final CommandExecutionService commandExecutionService;
    private final TestRunPolicy testRunPolicy;
    private final ScriptExecutionRepository scriptExecutionRepository;
    private final CommandExecutionRepository commandExecutionRepository;
    private final ApiAudit apiAudit;

    @Audited(action = COMMAND_RUN, targetId = "#input.machineId", compare = false,
            details = {
                    @AuditDetail(key = MACHINE_IDS, value = "{#input.machineId}"),
                    @AuditDetail(key = COMMAND, value = "#input.command"),
                    @AuditDetail(key = SHELL, value = "#input.shell"),
                    @AuditDetail(key = PRIVILEGE_LEVEL, value = "#input.privilegeLevel"),
                    @AuditDetail(key = EXECUTION_IDS, value = "{#result.executionId}")})
    public DispatchResponse runCommand(RunCommandInput input, String initiatedBy) {
        deviceService.verifyDispatchable(input.getMachineId());

        String executionId = UUID.randomUUID().toString();

        if (testRunPolicy.isTestRun()) {
            commandExecutionService.createBatch(executionId, input.getCommand(), input.getShell(),
                    List.of(input.getMachineId()), input.getPrivilegeLevel(), input.getTimeoutSeconds(), initiatedBy);
        }

        CommandMessage message = CommandMessage.builder()
                .executionId(executionId)
                .code(input.getCommand())
                .shell(input.getShell())
                .privilegeLevel(input.getPrivilegeLevel())
                .timeout(input.getTimeoutSeconds())
                .build();

        commandNatsPublisher.publishCommand(input.getMachineId(), message);

        log.info("Dispatched command executionId={} machineId={} shell={} privilegeLevel={}",
                executionId, input.getMachineId(), input.getShell(), input.getPrivilegeLevel());
        return DispatchResponse.builder()
                .executionId(executionId)
                .build();
    }

    /**
     * Dispatch one ad-hoc command to several machines under a single shared
     * {@code executionId}, persisting one QUEUED {@code CommandExecution} row per
     * machine first ({@code initiatedBy} attributes the dispatch).
     */
    @Audited(action = COMMAND_RUN, compare = false,
            targetId = "#input.machineIds.size() == 1 ? #input.machineIds[0] : null",
            details = {
                    @AuditDetail(key = MACHINE_IDS, value = "#input.machineIds"),
                    @AuditDetail(key = COMMAND, value = "#input.command"),
                    @AuditDetail(key = SHELL, value = "#input.shell"),
                    @AuditDetail(key = PRIVILEGE_LEVEL, value = "#input.privilegeLevel"),
                    @AuditDetail(key = EXECUTION_IDS, value = "{#result.executionId}")})
    public DispatchResponse batchRunCommand(BatchRunCommandInput input, String initiatedBy) {
        List<String> machineIds = input.getMachineIds().stream().distinct().toList();

        // Verify every target up front — reject the whole batch if any machine
        // is unknown or in an inactive status, so we never half-dispatch.
        deviceService.verifyDispatchable(machineIds);

        String executionId = UUID.randomUUID().toString();

        // Persist one RUNNING row per machine (tenant-scoped, via the service) before
        // anything hits the wire — the agent's result transitions each row later.
        commandExecutionService.createBatch(executionId, input.getCommand(), input.getShell(),
                machineIds, input.getPrivilegeLevel(), input.getTimeoutSeconds(), initiatedBy);

        // Fan out the same payload (one executionId) to every machine.
        CommandMessage message = CommandMessage.builder()
                .executionId(executionId)
                .code(input.getCommand())
                .shell(input.getShell())
                .privilegeLevel(input.getPrivilegeLevel())
                .timeout(input.getTimeoutSeconds())
                .build();

        machineIds.forEach(machineId -> commandNatsPublisher.publishCommand(machineId, message));

        log.info("Dispatched batch command executionId={} to {} machines", executionId, machineIds.size());
        return DispatchResponse.builder()
                .executionId(executionId)
                .build();
    }

    /**
     * Dispatch a cancel request for an in-flight execution.
     */
    public DispatchResponse cancelExecution(CancelExecutionInput input) {
        String machineId = input.getMachineId();
        String executionId = input.getExecutionId();
        return apiAudit.cancelExecution(machineId, executionId, () -> executionRowId(machineId, executionId),
                () -> {
                    deviceService.verifyExists(machineId);
                    return publishCancel(input);
                });
    }

    private String executionRowId(String machineId, String executionId) {
        List<ScriptExecution> scripts =
                scriptExecutionRepository.findAllByMachineIdAndExecutionId(machineId, executionId);
        if (scripts.size() == 1) {
            return scripts.getFirst().getId();
        }
        if (!scripts.isEmpty()) {
            return executionId;
        }
        return commandExecutionRepository.findByMachineIdAndExecutionId(machineId, executionId)
                .map(CommandExecution::getId)
                .orElse(executionId);
    }

    private DispatchResponse publishCancel(CancelExecutionInput input) {
        CancelMessage message = CancelMessage.builder()
                .executionId(input.getExecutionId())
                .build();

        commandNatsPublisher.publishCancel(input.getMachineId(), message);

        log.info("Dispatched cancel executionId={} machineId={}",
                input.getExecutionId(), input.getMachineId());
        return DispatchResponse.builder()
                .executionId(input.getExecutionId())
                .build();
    }
}
