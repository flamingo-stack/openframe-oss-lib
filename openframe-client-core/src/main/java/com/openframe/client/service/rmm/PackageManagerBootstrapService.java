package com.openframe.client.service.rmm;

import java.util.List;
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

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.openframe.core.crypto.service.SecretPurpose.SCRIPT_ENV_VAR;

@Service
@ConditionalOnProperty(name = "openframe.rmm.package-manager-bootstrap.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class PackageManagerBootstrapService {

    private static final Set<SystemScriptCode> CHOCOLATEY_SCRIPTS =
            Set.of(SystemScriptCode.INSTALL_CHOCOLATEY, SystemScriptCode.UPGRADE_CHOCOLATEY);
    private static final long NO_COOLDOWN = 0;
    private static final long BLOCKED_UPGRADE_RETRY_SECONDS = Duration.ofDays(1).toSeconds();

    private final MachineRepository machineRepository;
    private final ScriptRepository scriptRepository;
    private final ScriptExecutionRepository scriptExecutionRepository;
    private final ScriptBootstrapNatsPublisher scriptBootstrapNatsPublisher;
    private final EncryptionService encryptionService;
    private final TenantIdProvider tenantIdProvider;
    private final ChocolateyFeedPin chocolateyFeedPin;

    @Value("${openframe.rmm.package-manager-bootstrap.cooldown-seconds}")
    private long cooldownSeconds;

    public BootstrapDispatch dispatchInstall(String machineId, PackageManagerType packageManager) {
        SystemScriptCode bootstrapScript = packageManager.bootstrapScript();
        return dispatchInstall(machineId, packageManager, bootstrapScript);
    }

    public BootstrapDispatch dispatchInstall(String machineId, PackageManagerType packageManager,
                                             SystemScriptCode bootstrapScript) {
        return dispatchScript(machineId, packageManager, bootstrapScript, cooldownSeconds);
    }

    public void dispatchChocolateyUpgrade(String machineId) {
        dispatchScript(machineId, PackageManagerType.CHOCO, SystemScriptCode.UPGRADE_CHOCOLATEY, cooldownSeconds);
    }

    public void retryBlockedChocolateyUpgrade(String machineId) {
        dispatchScript(machineId, PackageManagerType.CHOCO, SystemScriptCode.UPGRADE_CHOCOLATEY,
                BLOCKED_UPGRADE_RETRY_SECONDS);
    }

    public boolean resendChocolateyUpgrade(String machineId) {
        BootstrapDispatch dispatch =
                dispatchScript(machineId, PackageManagerType.CHOCO, SystemScriptCode.UPGRADE_CHOCOLATEY, NO_COOLDOWN);
        return dispatch.isNewlyDispatched();
    }

    private BootstrapDispatch dispatchScript(String machineId, PackageManagerType packageManager,
                                             SystemScriptCode bootstrapScript, long cooldown) {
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
            if (isWithinCooldown(execution, cooldown)) {
                log.debug("Bootstrap for machineId={} scriptId={} dispatched at {} is within the cooldown — skipping",
                        machineId, script.getId(), execution.getDispatchedAt());
                return BootstrapDispatch.notRunning();
            }
        }

        if (CHOCOLATEY_SCRIPTS.contains(bootstrapScript) && !chocolateyFeedPin.isAvailable()) {
            log.warn("No Chocolatey version from the feed catalog, not dispatching {} to machineId={}",
                    bootstrapScript, machineId);
            return BootstrapDispatch.notRunning();
        }

        List<String> args = scriptArgs(bootstrapScript, script);
        String executionId = dispatch(tenantId, machineId, packageManager, script, args);
        return BootstrapDispatch.dispatched(executionId);
    }

    private List<String> scriptArgs(SystemScriptCode bootstrapScript, Script script) {
        if (CHOCOLATEY_SCRIPTS.contains(bootstrapScript)) {
            return chocolateyFeedPin.scriptArgs();
        }
        return ScriptArgsTokenizer.tokenize(script.getDefaultArgs());
    }

    private static boolean isInFlight(ScriptExecution execution) {
        ExecutionStatus status = execution.getStatus();
        return status == ExecutionStatus.QUEUED || status == ExecutionStatus.RUNNING;
    }

    private static boolean isWithinCooldown(ScriptExecution execution, long cooldown) {
        Instant dispatchedAt = execution.getDispatchedAt();
        Instant cooldownStart = Instant.now().minusSeconds(cooldown);
        return dispatchedAt != null && dispatchedAt.isAfter(cooldownStart);
    }

    private String dispatch(String tenantId, String machineId, PackageManagerType packageManager, Script script,
                            List<String> args) {
        String executionId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        scriptExecutionRepository.save(ScriptExecution.builder()
                .tenantId(tenantId)
                .executionId(executionId)
                .scriptId(script.getId())
                .machineId(machineId)
                .privilegeLevel(script.getPrivilegeLevel())
                .timeoutSeconds(script.getDefaultTimeoutSeconds())
                .source(ExecutionSource.SYSTEM_BOOTSTRAP)
                .packageManager(packageManager)
                .status(ExecutionStatus.RUNNING)
                .dispatchedAt(now)
                .statusChangedAt(now)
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
                .args(args)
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
