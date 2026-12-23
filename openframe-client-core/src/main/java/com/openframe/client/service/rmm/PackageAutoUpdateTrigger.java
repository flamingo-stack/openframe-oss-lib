package com.openframe.client.service.rmm;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.auth.AgentAudit.AutoUpdateOrder;
import com.openframe.data.document.packagesearch.BrewPackageType;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.RunningExecutionRows;
import com.openframe.data.document.rmm.script.Script;
import com.openframe.data.document.rmm.script.ScriptType;
import com.openframe.data.document.rmm.software.PackageAutoUpdatePolicy;
import com.openframe.data.document.rmm.software.PackageUpdateSettings;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareActionKind;
import com.openframe.data.document.rmm.software.SoftwareActionResult;
import com.openframe.data.document.rmm.software.SoftwareActionStatus;
import com.openframe.data.document.rmm.software.SoftwareBundleMode;
import com.openframe.data.document.rmm.software.SoftwareExecutionId;
import com.openframe.data.nats.packageupdate.PackageAutoUpdateWithdrawal;
import com.openframe.data.nats.packageupdate.PackageUpdateDispatchService;
import com.openframe.data.nats.packageupdate.PackageUpdateEligibilityService;
import com.openframe.data.repository.device.MachineOrganizationLookup;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.PackageAutoUpdatePolicyRepository;
import com.openframe.data.repository.rmm.ScriptRepository;
import com.openframe.data.repository.rmm.SoftwareActionResultRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.software.PackageCatalogVersions;
import com.openframe.data.service.rmm.software.PackageManagerRegistry;
import com.openframe.data.service.rmm.MachinePlatformResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

// Brings every device with an enabled auto-update policy to the catalog's latest version of its package.
// One job per package and version: devices that reach a version later join the same Software Actions row.
@Slf4j
@Component
@ConditionalOnProperty(name = {"spring.cloud.stream.enabled", "openframe.rmm.software.enabled"}, havingValue = "true")
@RequiredArgsConstructor
public class PackageAutoUpdateTrigger {

    private final PackageAutoUpdatePolicyRepository policyRepository;
    private final PackageCatalogVersions catalogVersions;
    private final PackageUpdateEligibilityService packageUpdateEligibility;
    private final PackageManagerRegistry packageManagerRegistry;
    private final ScriptRepository scriptRepository;
    private final SoftwareActionResultRepository actionResultRepository;
    private final PackageUpdateDispatchService packageUpdateDispatchService;
    private final PackageAutoUpdateWithdrawal withdrawal;
    private final TenantIdProvider tenantIdProvider;
    private final MachinePlatformResolver machinePlatformResolver;
    private final AgentAudit agentAudit;
    private final MachineRepository machineRepository;

    public void run() {
        String tenantId = tenantIdProvider.getTenantId();
        Map<PackageKey, List<PackageAutoUpdatePolicy>> byPackage = policyRepository.findByTenantIdAndEnabledTrue(tenantId)
                .stream()
                .collect(groupingBy(PackageKey::of, LinkedHashMap::new, toList()));
        byPackage.forEach((pkg, policies) -> {
            try {
                if (catalogVersions.hasLatest(pkg.manager(), pkg.name(), pkg.brewType())) {
                    orderOutdated(tenantId, pkg, catalogVersions.latest(pkg.manager(), pkg.name(), pkg.brewType()),
                            policies);
                }
            } catch (Exception e) {
                log.error("Auto-update of {}/{} failed", pkg.manager(), pkg.name(), e);
            }
        });
    }

    private void orderOutdated(String tenantId, PackageKey pkg, String version, List<PackageAutoUpdatePolicy> policies) {
        List<PackageAutoUpdatePolicy> outdated = policies.stream()
                .filter(policy -> !version.equals(policy.getLastVersion()))
                .toList();
        if (outdated.isEmpty()) {
            return;
        }
        // a device whose agent cannot take the order yet stays outdated and is ordered once it can; one that cannot run
        // the manager is never ordered
        List<String> outdatedMachines = machineIds(outdated);
        List<String> supporting = machinePlatformResolver.supporting(outdatedMachines, pkg.manager());
        Set<String> eligible = packageUpdateEligibility.eligibleConnectedMachines(SoftwareAction.UPDATE, supporting);
        List<PackageAutoUpdatePolicy> due = outdated.stream()
                .filter(policy -> eligible.contains(policy.getMachineId()))
                .toList();
        if (due.isEmpty()) {
            return;
        }
        String executionId = SoftwareExecutionId.forAutoUpdate(tenantId, pkg.manager(), pkg.name(), version);
        AutoUpdateOrder order = new AutoUpdateOrder(tenantId, executionId, pkg.name(), version, machineIds(due));
        agentAudit.orderAutoUpdate(order, () -> sendOrder(order, pkg, due));
    }

    private void sendOrder(AutoUpdateOrder order, PackageKey pkg, List<PackageAutoUpdatePolicy> due) {
        Script script = updateScript(order.tenantId(), pkg.manager());
        // the previous order or its retry, still held by the engine, would replace this one on the agent
        due.forEach(policy -> withdrawal.withdraw(policy, "a newer version is ordered"));

        recordJob(order, pkg);
        RunningExecutionRows rows = RunningExecutionRows.builder()
                .tenantId(order.tenantId())
                .executionId(order.executionId())
                .scriptId(script.getId())
                .privilegeLevel(script.getPrivilegeLevel())
                .timeoutSeconds(script.getDefaultTimeoutSeconds())
                .source(ExecutionSource.PACKAGE_AUTO_UPDATE)
                .packageManager(pkg.manager())
                .packageName(pkg.name())
                .softwareAction(SoftwareAction.UPDATE)
                .build();
        bySettings(due).forEach((settings, group) -> sendToGroup(order, pkg, rows, settings, group));
        log.info("Auto-update ordered package={}/{} version={} machines={} executionId={}",
                pkg.manager(), pkg.name(), order.version(), due.size(), order.executionId());
    }

    // every tenant is seeded with the update scripts, so a missing one is a broken tenant, not a skip
    private Script updateScript(String tenantId, PackageManagerType manager) {
        String name = packageManagerRegistry.handlerFor(manager).scriptCode(SoftwareAction.UPDATE).canonicalName();
        return scriptRepository.findByTenantIdAndNameAndType(tenantId, name, ScriptType.SOFTWARE)
                .orElseThrow(() -> new IllegalStateException("Update script " + name + " is not seeded for tenant " + tenantId));
    }

    private void recordJob(AutoUpdateOrder order, PackageKey pkg) {
        String tenantId = order.tenantId();
        SoftwareActionResult job = actionResultRepository.findByTenantIdAndExecutionId(tenantId, order.executionId())
                .orElseGet(() -> newJob(order, pkg));
        Set<String> targets = new LinkedHashSet<>(job.getMachineIds());
        targets.addAll(order.machineIds());
        job.setMachineIds(new ArrayList<>(targets));
        job.setTotalMachineCount(targets.size());
        job.setOrganizationIds(withOrganizationsOf(job, tenantId, order.machineIds(), targets));
        actionResultRepository.save(job);
    }

    private static SoftwareActionResult newJob(AutoUpdateOrder order, PackageKey pkg) {
        Instant now = Instant.now();
        return SoftwareActionResult.builder()
                .id(order.executionId())
                .tenantId(order.tenantId())
                .executionId(order.executionId())
                .action(SoftwareAction.UPDATE)
                .kind(SoftwareActionKind.AUTO_UPDATE)
                .packageManager(pkg.manager())
                .packageName(pkg.name())
                .version(order.version())
                .status(SoftwareActionStatus.IN_PROGRESS)
                .mode(SoftwareBundleMode.NOW)
                .machineIds(List.of())
                .dispatchedAt(now)
                .createdAt(now)
                .build();
    }

    // a device added to the job brings its customer now; the customers already on the job stay with the devices they
    // came with. A job written before the stamp has none yet, so all its devices are read
    private List<String> withOrganizationsOf(SoftwareActionResult job, String tenantId, List<String> addedMachineIds,
                                             Set<String> allMachineIds) {
        List<String> stamped = job.getOrganizationIds();
        Collection<String> unstamped = stamped == null ? allMachineIds : addedMachineIds;
        Map<String, String> organizationByMachine = machineRepository.findCurrentOrganizationIds(tenantId, unstamped);
        Set<String> organizations = new TreeSet<>(stamped == null ? List.of() : stamped);
        organizations.addAll(MachineOrganizationLookup.distinctOrganizations(organizationByMachine, unstamped));
        return new ArrayList<>(organizations);
    }

    // groupingBy refuses a null key, and a policy without settings is a group of its own
    private static Map<PackageUpdateSettings, List<PackageAutoUpdatePolicy>> bySettings(List<PackageAutoUpdatePolicy> policies) {
        Map<PackageUpdateSettings, List<PackageAutoUpdatePolicy>> groups = new LinkedHashMap<>();
        policies.forEach(policy -> groups.computeIfAbsent(policy.getSettings(), _ -> new ArrayList<>()).add(policy));
        return groups;
    }

    private void sendToGroup(AutoUpdateOrder order, PackageKey pkg, RunningExecutionRows rows,
                             PackageUpdateSettings settings, List<PackageAutoUpdatePolicy> group) {
        RunningExecutionRows groupRows = rows.toBuilder().machineIds(machineIds(group)).build();
        String requestId = packageUpdateDispatchService.dispatchAutoUpdate(groupRows, pkg.brewType(), settings);
        List<String> policyIds = group.stream().map(PackageAutoUpdatePolicy::getId).toList();
        policyRepository.markOrdered(policyIds, order.version(), requestId);
    }

    private static List<String> machineIds(List<PackageAutoUpdatePolicy> policies) {
        return policies.stream().map(PackageAutoUpdatePolicy::getMachineId).toList();
    }

    private record PackageKey(PackageManagerType manager, String name, BrewPackageType brewType) {

        static PackageKey of(PackageAutoUpdatePolicy policy) {
            return new PackageKey(policy.getPackageManager(), policy.getPackageName(), policy.getBrewPackageType());
        }
    }
}
