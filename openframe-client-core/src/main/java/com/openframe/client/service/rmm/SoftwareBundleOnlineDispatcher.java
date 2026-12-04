package com.openframe.client.service.rmm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.DeliveryChannel;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.script.RunningExecutionRows;
import com.openframe.data.document.rmm.script.Script;
import com.openframe.data.document.rmm.script.ScriptType;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareBundle;
import com.openframe.data.document.rmm.software.SoftwareBundlePackage;
import com.openframe.data.document.rmm.software.SoftwareExecutionId;
import com.openframe.data.document.rmm.software.SoftwareScriptCode;
import com.openframe.data.nats.packageupdate.PackageUpdateDispatchService;
import com.openframe.data.nats.rmm.model.ScriptMessage;
import com.openframe.data.nats.rmm.publisher.SoftwareNatsPublisher;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.repository.rmm.ScriptRepository;
import com.openframe.data.service.rmm.software.ChocoOwnershipRule;
import com.openframe.data.service.rmm.software.ChocoPackageOwnership;
import com.openframe.data.service.rmm.software.PackageAutoUpdatePolicyService;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import com.openframe.data.service.rmm.software.PackageManagerHandler;
import com.openframe.data.service.rmm.software.PackageManagerRegistry;
import com.openframe.data.nats.packageupdate.PackageUpdateEligibilityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.function.SingletonSupplier;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(name = "openframe.rmm.software.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class SoftwareBundleOnlineDispatcher {

    private final ScriptRepository scriptRepository;
    private final PackageManagerRegistry packageManagerRegistry;
    private final ScriptExecutionRepository scriptExecutionRepository;
    private final SoftwareNatsPublisher softwareNatsPublisher;
    private final ScriptDeliveryRetryStore retryStore;
    private final PackageManagerAvailability packageManagerAvailability;
    private final PackageUpdateEligibilityService packageUpdateEligibility;
    private final PackageUpdateDispatchService packageUpdateDispatchService;
    private final PackageAutoUpdatePolicyService autoUpdatePolicyService;
    private final ChocoPackageOwnership chocoPackageOwnership;

    public void dispatch(SoftwareBundle bundle, Machine machine) {
        if (bundle.getPackages() == null || bundle.getPackages().isEmpty()) {
            return;
        }
        if (!packageManagerAvailability.isSoftwareManageable(machine)) {
            log.info("Skipping software bundle bundleId={} for machineId={} — no usable package manager reported",
                    bundle.getId(), machine.getMachineId());
            return;
        }
        boolean viaOrder = packageUpdateEligibility.isEligible(bundle.getAction(), machine);
        Supplier<ChocoOwnershipRule> chocoOwnership = SingletonSupplier.of(chocoPackageOwnership::forCurrentTenant);
        for (SoftwareBundlePackage pkg : bundle.getPackages()) {
            dispatchPackage(bundle, pkg, machine, viaOrder, chocoOwnership);
        }
    }

    private void dispatchPackage(SoftwareBundle bundle, SoftwareBundlePackage pkg, Machine machine, boolean viaOrder,
                                 Supplier<ChocoOwnershipRule> chocoOwnership) {
        String machineId = machine.getMachineId();
        if (packageManagerRegistry.isDisabled(pkg.getPackageManager())) {
            log.info("Skipping package {}/{} of bundle {} for machine {} — package manager {} is disabled",
                    pkg.getPackageManager(), pkg.getPackageName(), bundle.getId(), machineId, pkg.getPackageManager());
            return;
        }
        PackageManagerHandler handler = packageManagerRegistry.handlerFor(pkg.getPackageManager());
        SoftwareScriptCode code = handler.scriptCode(bundle.getAction());

        Optional<Script> found = scriptRepository.findByTenantIdAndNameAndType(
                bundle.getTenantId(), code.canonicalName(), ScriptType.SOFTWARE);
        if (found.isEmpty()) {
            log.warn("Software script {} not seeded for tenant {} — skipping package {} of bundle {}",
                    code.canonicalName(), bundle.getTenantId(), pkg.getPackageName(), bundle.getId());
            return;
        }
        Script script = found.get();

        if (!PackageManagerAvailability.isSupportedOn(machine, pkg.getPackageManager())) {
            log.debug("Skipping package {}/{} for machine {} — the device does not support {}",
                    pkg.getPackageManager(), pkg.getPackageName(), machineId, pkg.getPackageManager());
            return;
        }
        OsType osType = machine.getOsType();
        if (osType == null || script.getSupportedPlatforms() == null
                || !script.getSupportedPlatforms().contains(osType)) {
            log.debug("Skipping package {}/{} for machine {} — OS {} not supported by {} ({})",
                    pkg.getPackageManager(), pkg.getPackageName(), machineId, osType,
                    code.canonicalName(), script.getSupportedPlatforms());
            return;
        }
        if (isChocoUpdate(bundle, pkg) && !chocoOwnership.get().owns(machine, pkg.getPackageName())) {
            log.debug("Skipping package {}/{} for machine {} — the device does not own the package",
                    pkg.getPackageManager(), pkg.getPackageName(), machineId);
            return;
        }

        String executionId = SoftwareExecutionId.forBundle(bundle.getId(), pkg.getPackageManager(), pkg.getPackageName());
        RunningExecutionRows rows = RunningExecutionRows.builder()
                .tenantId(bundle.getTenantId())
                .executionId(executionId)
                .scriptId(script.getId())
                .machineIds(List.of(machineId))
                .privilegeLevel(script.getPrivilegeLevel())
                .timeoutSeconds(script.getDefaultTimeoutSeconds())
                .initiatedBy(bundle.getCreatedBy())
                .source(ExecutionSource.MANUAL)
                .packageManager(pkg.getPackageManager())
                .packageName(pkg.getPackageName())
                .softwareAction(bundle.getAction())
                .softwareBundleId(bundle.getId())
                .build();
        if (viaOrder) {
            autoUpdatePolicyService.turnOn(rows, pkg.getBrewPackageType(), pkg.getSoftwareId(),
                    bundle.getAutoUpdate(), bundle.getUpdateSettings());
            packageUpdateDispatchService.dispatchAdminUpdate(rows, pkg.getBrewPackageType(), bundle.getUpdateSettings());
            return;
        }

        List<String> args = handler.buildArgs(pkg.getPackageName(), pkg.getBrewPackageType());
        scriptExecutionRepository.saveQueued(rows);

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

        log.info("Dispatched software bundle fire bundleId={} executionId={} package={} manager={} action={} machine={}",
                bundle.getId(), executionId, pkg.getPackageName(), pkg.getPackageManager(), bundle.getAction(), machineId);
    }

    private static boolean isChocoUpdate(SoftwareBundle bundle, SoftwareBundlePackage pkg) {
        return pkg.getPackageManager() == PackageManagerType.CHOCO && bundle.getAction() == SoftwareAction.UPDATE;
    }
}
