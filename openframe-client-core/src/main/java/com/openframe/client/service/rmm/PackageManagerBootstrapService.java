package com.openframe.client.service.rmm;

import java.util.List;
import com.openframe.client.service.auth.AgentAudit;
import com.openframe.data.document.rmm.script.ScriptEnvVar;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.bootstrap.SystemScriptCode;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.Script;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.script.ScriptType;
import com.openframe.data.nats.rmm.model.ScriptMessage;
import com.openframe.data.nats.rmm.publisher.ScriptBootstrapNatsPublisher;
import com.openframe.data.nats.rmm.util.ScriptArgsTokenizer;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.repository.rmm.ScriptRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static com.openframe.core.crypto.service.SecretPurpose.SCRIPT_ENV_VAR;

@Service
@ConditionalOnProperty(name = "openframe.rmm.package-manager-bootstrap.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class PackageManagerBootstrapService {

    private final MachineRepository machineRepository;
    private final ScriptRepository scriptRepository;
    private final ScriptExecutionRepository scriptExecutionRepository;
    private final ScriptBootstrapNatsPublisher scriptBootstrapNatsPublisher;
    private final EncryptionService encryptionService;
    private final TenantIdProvider tenantIdProvider;
    private final AgentAudit agentAudit;

    @Value("${openframe.rmm.package-manager-bootstrap.cooldown-seconds}")
    private long cooldownSeconds;

    public BootstrapDispatch dispatchInstall(String machineId, PackageManagerType packageManager) {
        SystemScriptCode bootstrapScript = packageManager.bootstrapScript();
        return dispatchInstall(machineId, packageManager, bootstrapScript);
    }

    public BootstrapDispatch dispatchInstall(String machineId, PackageManagerType packageManager,
                                             SystemScriptCode bootstrapScript) {
        Optional<Machine> foundMachine = machineRepository.findByMachineId(machineId);
        if (foundMachine.isEmpty()) {
            log.warn("Package-manager report for unknown machine {}, ignoring", machineId);
            return BootstrapDispatch.notRunning();
        }
        Machine machine = foundMachine.get();
        DeviceStatus status = machine.getStatus();
        if (!DeviceStatus.CONNECTED.contains(status)) {
            log.debug("Ignoring package-manager report for machineId={} in status {}", machineId, status);
            return BootstrapDispatch.notRunning();
        }

        String tenantId = machine.getTenantId();
        Optional<Script> foundScript = scriptRepository.findByTenantIdAndNameAndType(
                tenantId, bootstrapScript.canonicalName(), ScriptType.SYSTEM);
        if (foundScript.isEmpty()) {
            log.warn("Bootstrap script {} not seeded for tenant {}, ignoring report from machineId={}",
                    bootstrapScript, tenantId, machineId);
            return BootstrapDispatch.notRunning();
        }
        Script script = foundScript.get();

        Optional<ScriptExecution> last = scriptExecutionRepository
                .findFirstByTenantIdAndMachineIdAndScriptIdAndSourceOrderByDispatchedAtDesc(
                        tenantId, machineId, script.getId(), ExecutionSource.SYSTEM_BOOTSTRAP);
        if (last.isPresent()) {
            ScriptExecution execution = last.get();
            if (isInFlight(execution)) {
                log.debug("Bootstrap already in flight for machineId={} scriptId={} executionId={} — skipping",
                        machineId, script.getId(), execution.getExecutionId());
                String inFlightExecutionId = execution.getExecutionId();
                return BootstrapDispatch.running(inFlightExecutionId);
            }
            if (isWithinCooldown(execution)) {
                log.debug("Bootstrap for machineId={} scriptId={} dispatched at {} is within the cooldown — skipping",
                        machineId, script.getId(), execution.getDispatchedAt());
                return BootstrapDispatch.notRunning();
            }
        }

        String executionId = agentAudit.installPackageManager(machine, packageManager, script.getId(),
                () -> dispatch(machine, packageManager, script));
        return BootstrapDispatch.running(executionId);
    }

    private static boolean isInFlight(ScriptExecution execution) {
        ExecutionStatus status = execution.getStatus();
        return status == ExecutionStatus.QUEUED || status == ExecutionStatus.RUNNING;
    }

    private boolean isWithinCooldown(ScriptExecution execution) {
        Instant dispatchedAt = execution.getDispatchedAt();
        Instant cooldownStart = Instant.now().minusSeconds(cooldownSeconds);
        return dispatchedAt != null && dispatchedAt.isAfter(cooldownStart);
    }

    private String dispatch(Machine machine, PackageManagerType packageManager, Script script) {
        String tenantId = machine.getTenantId();
        String machineId = machine.getMachineId();
        String executionId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        scriptExecutionRepository.save(ScriptExecution.builder()
                .tenantId(tenantId)
                .executionId(executionId)
                .scriptId(script.getId())
                .machineId(machineId)
                .organizationId(machine.getOrganizationId())
                .privilegeLevel(script.getPrivilegeLevel())
                .timeoutSeconds(script.getDefaultTimeoutSeconds())
                .source(ExecutionSource.SYSTEM_BOOTSTRAP)
                .packageManager(packageManager)
                .status(ExecutionStatus.RUNNING)
                .dispatchedAt(now)
                .statusChangedAt(now)
                .parentEventId(agentAudit.parentEventId())
                .rootEventId(agentAudit.rootEventId())
                .build());

        // the agent gets a stored secret in the clear
        List<ScriptEnvVar> storedEnvVars = script.getEnvVars();
        List<ScriptEnvVar> envVars = ScriptEnvVar.revealAll(storedEnvVars, this::decrypt);
        scriptBootstrapNatsPublisher.publishBootstrapScript(machineId, ScriptMessage.builder()
                .executionId(executionId)
                .scriptId(script.getId())
                .machineId(machineId)
                .code(script.getScriptBody())
                .shell(script.getShell())
                .privilegeLevel(script.getPrivilegeLevel())
                .args(ScriptArgsTokenizer.tokenize(script.getDefaultArgs()))
                .timeoutSeconds(script.getDefaultTimeoutSeconds())
                .envVars(envVars)
                .build());

        log.info("Dispatched {} bootstrap: machineId={} executionId={} scriptId={}",
                packageManager, machineId, executionId, script.getId());
        return executionId;
    }

    private String decrypt(String ciphertext) {
        String tenantId = tenantIdProvider.getTenantId();
        EncryptionContext context = EncryptionContext.forTenant(tenantId, SCRIPT_ENV_VAR);
        return encryptionService.decrypt(ciphertext, context);
    }
}
