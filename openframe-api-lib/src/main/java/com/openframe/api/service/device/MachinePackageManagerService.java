package com.openframe.api.service.device;

import com.openframe.api.dto.device.MachinePackageManagerResponse;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MachinePackageManagerDetails;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.util.stream.Collectors.toSet;
import static org.springframework.util.CollectionUtils.isEmpty;

@Service
@RequiredArgsConstructor
public class MachinePackageManagerService {

    private static final Set<ExecutionStatus> FAILED_INSTALL =
            EnumSet.of(ExecutionStatus.SCRIPT_ERROR, ExecutionStatus.FAILED);
    private static final MachinePackageManagerDetails NOTHING_KNOWN = new MachinePackageManagerDetails();

    private final PackageManagerAvailability packageManagerAvailability;
    private final ScriptExecutionRepository scriptExecutionRepository;
    private final TenantIdProvider tenantIdProvider;

    public List<MachinePackageManagerResponse> detailsOf(Machine machine) {
        Map<PackageManagerType, PackageManagerState> states = machine.getPackageManagers();
        if (isEmpty(states)) {
            return List.of();
        }
        return Arrays.stream(PackageManagerType.values())
                .filter(states::containsKey)
                .map(manager -> detailsOf(machine, manager))
                .toList();
    }

    public Set<String> installingAmong(Collection<String> bootstrapExecutionIds) {
        if (isEmpty(bootstrapExecutionIds)) {
            return Set.of();
        }
        String tenantId = tenantIdProvider.getTenantId();
        List<ScriptExecution> executions =
                scriptExecutionRepository.findByTenantIdAndExecutionIdIn(tenantId, bootstrapExecutionIds);
        return executions.stream()
                .filter(MachinePackageManagerService::hasNotFailed)
                .map(ScriptExecution::getExecutionId)
                .collect(toSet());
    }

    private MachinePackageManagerResponse detailsOf(Machine machine, PackageManagerType manager) {
        PackageManagerState state = machine.getPackageManagers().get(manager);
        MachinePackageManagerDetails details = storedDetails(machine, manager);
        boolean managed = isManaged(manager, details);
        String version = details.getVersion();
        Instant versionChangedAt = details.getVersionChangedAt();
        String bootstrapExecutionId = details.getBootstrapExecutionId();
        return MachinePackageManagerResponse.builder()
                .type(manager)
                .state(state)
                .managed(managed)
                .version(version)
                .versionChangedAt(versionChangedAt)
                .bootstrapExecutionId(bootstrapExecutionId)
                .build();
    }

    private boolean isManaged(PackageManagerType manager, MachinePackageManagerDetails details) {
        Boolean supported = details.getSupported();
        return Boolean.TRUE.equals(supported) && packageManagerAvailability.isEnabled(manager);
    }

    private static MachinePackageManagerDetails storedDetails(Machine machine, PackageManagerType manager) {
        Map<PackageManagerType, MachinePackageManagerDetails> stored = machine.getPackageManagerDetails();
        if (stored == null) {
            return NOTHING_KNOWN;
        }
        return stored.getOrDefault(manager, NOTHING_KNOWN);
    }

    private static boolean hasNotFailed(ScriptExecution execution) {
        ExecutionStatus status = execution.getStatus();
        return !FAILED_INSTALL.contains(status);
    }
}
