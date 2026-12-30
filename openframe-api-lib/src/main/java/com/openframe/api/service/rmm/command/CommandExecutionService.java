package com.openframe.api.service.rmm.command;

import com.openframe.api.dto.command.CommandExecutionResponse;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.rmm.TestRunPolicy;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.script.ScriptShell;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.CommandExecutionRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Application-level operations on batch-command execution rows — the command
 * counterpart of {@code ScriptExecutionService}. Tenant scoping resolves
 * internally via {@link TenantIdProvider}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CommandExecutionService {

    private final CommandExecutionRepository commandExecutionRepository;
    private final TenantIdProvider tenantIdProvider;
    private final TestRunPolicy testRunPolicy;
    private final ApiAudit apiAudit;
    private final MachineRepository machineRepository;

    /**
     * Bulk-persist one {@link ExecutionStatus#QUEUED} row per target machine under a
     * shared {@code executionId} — backs batch command dispatch. Unique constraint is
     * {@code (tenantId, executionId, machineId)}.
     */
    public List<CommandExecution> createBatch(String executionId,
                                              String command,
                                              ScriptShell shell,
                                              List<String> machineIds,
                                              PrivilegeLevel privilegeLevel,
                                              Integer timeoutSeconds,
                                              String initiatedBy) {
        Instant now = Instant.now();
        boolean testRun = testRunPolicy.isTestRun();
        // the customer each device belongs to at dispatch stays on its row when the device later moves; a device
        // without a customer has no entry, so its row is written without one (null fields are left out)
        Map<String, String> organizationByMachine =
                machineRepository.findCurrentOrganizationIds(tenantIdProvider.getTenantId(), machineIds);
        List<CommandExecution> rows = machineIds.stream()
                .map(machineId -> buildQueuedRow(executionId, command, shell, machineId,
                        organizationByMachine.get(machineId), privilegeLevel, timeoutSeconds, initiatedBy, now, testRun))
                .toList();
        List<CommandExecution> saved = commandExecutionRepository.saveAll(rows);
        log.info("Persisted batch command execution rows: executionId={} machineCount={} initiatedBy={} testRun={} status=QUEUED",
                executionId, machineIds.size(), initiatedBy, testRun);
        return saved;
    }

    /**
     * Read back the current execution rows for a batch command dispatch — one row per
     * requested machine that exists. Tenant-scoped; rows may still be
     * {@link ExecutionStatus#RUNNING} when the agent has not reported yet. Mirror of
     * {@code ScriptExecutionService.getBatchResults} — backs the bulk command runner.
     */
    public List<CommandExecution> getBatchResults(String executionId, List<String> machineIds) {
        String tenantId = tenantIdProvider.getTenantId();
        return machineIds.stream()
                .map(machineId -> commandExecutionRepository
                        .findByTenantIdAndExecutionIdAndMachineId(tenantId, executionId, machineId))
                .flatMap(Optional::stream)
                .toList();
    }

    /** Returns the result visible within the current tenant and customer scope. */
    public @Nullable CommandExecutionResponse findResult(String machineId, String executionId) {
        return commandExecutionRepository.findByTenantIdAndExecutionIdAndMachineId(
                        tenantIdProvider.getTenantId(), executionId, machineId)
                .map(row -> new CommandExecutionResponse(row.getStatus(), row.getStdout(), row.getStderr(),
                        row.getError(), row.getExitCode()))
                .orElse(null);
    }

    private CommandExecution buildQueuedRow(String executionId,
                                             String command,
                                             ScriptShell shell,
                                             String machineId,
                                             String organizationId,
                                             PrivilegeLevel privilegeLevel,
                                             Integer timeoutSeconds,
                                             String initiatedBy,
                                             Instant now,
                                             boolean testRun) {
        return CommandExecution.builder()
                .tenantId(tenantIdProvider.getTenantId())
                .executionId(executionId)
                .command(command)
                .shell(shell)
                .machineId(machineId)
                .organizationId(organizationId)
                .privilegeLevel(privilegeLevel)
                .timeoutSeconds(timeoutSeconds)
                .initiatedBy(initiatedBy)
                .parentEventId(apiAudit.parentEventId())
                .rootEventId(apiAudit.rootEventId())
                .status(ExecutionStatus.QUEUED)
                .dispatchedAt(now)
                .statusChangedAt(now)
                .testRun(testRun)
                .build();
    }
}
