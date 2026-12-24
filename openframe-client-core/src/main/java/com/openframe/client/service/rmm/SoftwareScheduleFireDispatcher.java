package com.openframe.client.service.rmm;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.auth.AgentAudit.SentRuns;
import com.openframe.data.document.rmm.schedule.SoftwareSchedule;
import com.openframe.data.document.rmm.schedule.SoftwareSchedulePackage;
import com.openframe.data.document.rmm.script.DeliveryChannel;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.script.RunningExecutionRows;
import com.openframe.data.document.rmm.script.Script;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.script.ScriptType;
import com.openframe.data.document.rmm.software.SoftwareActionKind;
import com.openframe.data.document.rmm.software.SoftwareActionResult;
import com.openframe.data.document.rmm.software.SoftwareActionStatus;
import com.openframe.data.document.rmm.software.SoftwareBundleMode;
import com.openframe.data.document.rmm.software.SoftwareExecutionId;
import com.openframe.data.document.rmm.software.SoftwareScriptCode;
import com.openframe.data.nats.packageupdate.PackageUpdateDispatchService;
import com.openframe.data.nats.rmm.model.ScriptMessage;
import com.openframe.data.nats.rmm.publisher.SoftwareNatsPublisher;
import com.openframe.data.repository.device.MachineOrganizationLookup;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.repository.rmm.ScriptRepository;
import com.openframe.data.repository.rmm.SoftwareActionResultRepository;
import com.openframe.data.service.rmm.MachinePlatformResolver;
import com.openframe.data.service.rmm.software.PackageAutoUpdatePolicyService;
import com.openframe.data.service.rmm.software.PackageManagerHandler;
import com.openframe.data.service.rmm.software.PackageManagerRegistry;
import com.openframe.data.nats.packageupdate.PackageUpdateEligibilityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

@Component
@ConditionalOnProperty(name = "openframe.rmm.software.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class SoftwareScheduleFireDispatcher {

    private final ScriptRepository scriptRepository;
    private final PackageManagerRegistry packageManagerRegistry;
    private final ScriptExecutionRepository scriptExecutionRepository;
    private final SoftwareNatsPublisher softwareNatsPublisher;
    private final ScriptDeliveryRetryStore retryStore;
    private final MachinePlatformResolver machinePlatformResolver;
    private final PackageUpdateEligibilityService packageUpdateEligibility;
    private final PackageUpdateDispatchService packageUpdateDispatchService;
    private final PackageAutoUpdatePolicyService autoUpdatePolicyService;
    private final SoftwareActionResultRepository actionResultRepository;
    private final MachineRepository machineRepository;
    private final AgentAudit agentAudit;

    public void dispatch(SoftwareSchedule schedule, Instant runAt, List<String> machineIds) {
        agentAudit.runSoftwareSchedule(schedule, machineIds, () -> dispatchPackages(schedule, runAt, machineIds));
    }

    private SentRuns dispatchPackages(SoftwareSchedule schedule, Instant runAt, List<String> machineIds) {
        Map<String, OsType> osTypes = machinePlatformResolver.osTypesByMachineId(machineIds);
        Set<String> orderMachines = packageUpdateEligibility.eligibleMachines(schedule.getAction(), machineIds);
        List<SentRuns> sentRuns = new ArrayList<>();
        for (SoftwareSchedulePackage pkg : schedule.getPackages()) {
            sentRuns.add(dispatchPackage(schedule, runAt, pkg, machineIds, osTypes, orderMachines));
        }
        return SentRuns.merge(sentRuns);
    }

    private SentRuns dispatchPackage(SoftwareSchedule schedule, Instant runAt, SoftwareSchedulePackage pkg,
                                     List<String> machineIds, Map<String, OsType> osTypes, Set<String> orderMachines) {
        PackageManagerHandler handler = packageManagerRegistry.handlerFor(pkg.getPackageManager());
        SoftwareScriptCode code = handler.scriptCode(schedule.getAction());

        Optional<Script> found = scriptRepository.findByTenantIdAndNameAndType(
                schedule.getTenantId(), code.canonicalName(), ScriptType.SOFTWARE);
        if (found.isEmpty()) {
            log.warn("Software script {} not seeded for tenant {} — skipping package {} of schedule {}",
                    code.canonicalName(), schedule.getTenantId(), pkg.getPackageName(), schedule.getId());
            return SentRuns.none();
        }
        Script script = found.get();

        List<String> compatible = machinePlatformResolver.compatible(machineIds, osTypes, script.getSupportedPlatforms());
        List<String> supported = machinePlatformResolver.supporting(compatible, pkg.getPackageManager());
        if (supported.isEmpty()) {
            log.warn("Software schedule scheduleId={} package {}/{}: no compatible device among {} target(s) (supports {}) — skipped",
                    schedule.getId(), pkg.getPackageManager(), pkg.getPackageName(), machineIds.size(),
                    script.getSupportedPlatforms());
            return SentRuns.none();
        }

        String executionId = SoftwareExecutionId.forScheduleRun(schedule.getId(), runAt, pkg.getPackageManager(),
                pkg.getPackageName());
        List<String> targets = notYetInRun(schedule.getTenantId(), executionId, supported);
        if (targets.isEmpty()) {
            log.info("Software schedule scheduleId={} run {} package {}/{}: every device already has this run — skipped",
                    schedule.getId(), runAt, pkg.getPackageManager(), pkg.getPackageName());
            return SentRuns.none();
        }
        List<String> orderTargets = targets.stream().filter(orderMachines::contains).toList();
        List<String> scriptTargets = targets.stream().filter(id -> !orderMachines.contains(id)).toList();
        RunningExecutionRows rows = RunningExecutionRows.builder()
                .tenantId(schedule.getTenantId())
                .executionId(executionId)
                .scriptId(script.getId())
                .privilegeLevel(script.getPrivilegeLevel())
                .timeoutSeconds(script.getDefaultTimeoutSeconds())
                .initiatedBy(schedule.getCreatedBy())
                .source(ExecutionSource.SCHEDULED)
                .packageManager(pkg.getPackageManager())
                .packageName(pkg.getPackageName())
                .softwareAction(schedule.getAction())
                .softwareScheduleId(schedule.getId())
                .parentEventId(agentAudit.parentEventId())
                .rootEventId(agentAudit.rootEventId())
                .build();

        recordRun(schedule, runAt, pkg, executionId, targets);
        SentRuns sent = new SentRuns(targets, List.of(executionId), List.of(pkg.getPackageName()));
        if (!orderTargets.isEmpty()) {
            RunningExecutionRows orderRows = rows.toBuilder().machineIds(orderTargets).build();
            autoUpdatePolicyService.turnOn(orderRows, pkg.getBrewPackageType(), pkg.getSoftwareId(),
                    schedule.getAutoUpdate(), schedule.getUpdateSettings());
            packageUpdateDispatchService.dispatchAdminUpdate(orderRows, pkg.getBrewPackageType(),
                    schedule.getUpdateSettings());
        }
        if (scriptTargets.isEmpty()) {
            return sent;
        }

        List<String> args = handler.buildArgs(pkg.getPackageName(), pkg.getBrewPackageType());
        RunningExecutionRows scriptRows = rows.toBuilder().machineIds(scriptTargets).build();
        scriptExecutionRepository.saveQueued(scriptRows);

        scriptTargets.forEach(machineId -> sendScript(executionId, script, args, machineId));

        log.info("Dispatched software schedule fire scheduleId={} executionId={} package={} manager={} action={} machines={}",
                schedule.getId(), executionId, pkg.getPackageName(), pkg.getPackageManager(), schedule.getAction(),
                scriptTargets.size());
        return sent;
    }

    private void recordRun(SoftwareSchedule schedule, Instant runAt, SoftwareSchedulePackage pkg, String executionId,
                           List<String> targets) {
        String tenantId = schedule.getTenantId();
        Instant now = Instant.now();
        SoftwareActionResult run = actionResultRepository.findByTenantIdAndExecutionId(tenantId, executionId)
                .orElseGet(() -> newRun(schedule, runAt, pkg, executionId, now));
        Set<String> machineIds = new LinkedHashSet<>(run.getMachineIds() == null ? List.of() : run.getMachineIds());
        machineIds.addAll(targets);
        Set<String> organizationIds = new TreeSet<>(run.getOrganizationIds() == null ? List.of() : run.getOrganizationIds());
        organizationIds.addAll(MachineOrganizationLookup.distinctOrganizations(
                machineRepository.findCurrentOrganizationIds(tenantId, targets), targets));
        run.setMachineIds(new ArrayList<>(machineIds));
        run.setTotalMachineCount(machineIds.size());
        run.setOrganizationIds(new ArrayList<>(organizationIds));
        if (run.getDispatchedAt() == null) {
            run.setDispatchedAt(now);
        }
        actionResultRepository.save(run);
    }

    private static SoftwareActionResult newRun(SoftwareSchedule schedule, Instant runAt, SoftwareSchedulePackage pkg,
                                               String executionId, Instant now) {
        return SoftwareActionResult.builder()
                .id(executionId)
                .tenantId(schedule.getTenantId())
                .executionId(executionId)
                .action(schedule.getAction())
                .kind(SoftwareActionKind.valueOf(schedule.getAction().name()))
                .packageManager(pkg.getPackageManager())
                .packageName(pkg.getPackageName())
                .status(SoftwareActionStatus.IN_PROGRESS)
                .mode(SoftwareBundleMode.SCHEDULED)
                .scheduleId(schedule.getId())
                .scheduledAt(runAt)
                .initiatedBy(schedule.getCreatedBy())
                .createdAt(now)
                .build();
    }

    private List<String> notYetInRun(String tenantId, String executionId, List<String> machineIds) {
        Set<String> inRun = scriptExecutionRepository.findByTenantIdAndExecutionId(tenantId, executionId).stream()
                .map(ScriptExecution::getMachineId)
                .collect(Collectors.toSet());
        return machineIds.stream().filter(machineId -> !inRun.contains(machineId)).toList();
    }

    private void sendScript(String executionId, Script script, List<String> args, String machineId) {
        ScriptMessage message = ScriptMessage.builder()
                .executionId(executionId)
                .scriptId(script.getId())
                .machineId(machineId)
                .code(script.getScriptBody())
                .shell(script.getShell())
                .privilegeLevel(script.getPrivilegeLevel())
                .args(args)
                .timeoutSeconds(script.getDefaultTimeoutSeconds())
                .build();
        softwareNatsPublisher.publishSoftware(machineId, message);
        retryStore.store(executionId, machineId, DeliveryChannel.SOFTWARE, message);
    }
}
