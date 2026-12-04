package com.openframe.data.service.rmm.software;

import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static java.util.stream.Collectors.toSet;
import static org.springframework.util.CollectionUtils.isEmpty;

@Component
@RequiredArgsConstructor
public class ChocoPackageOwnership {

    private final MachineRepository machineRepository;
    private final TenantIdProvider tenantIdProvider;
    private final SoftwareSettingsService softwareSettingsService;

    public ChocoOwnershipRule forCurrentTenant() {
        boolean updatesExisting = softwareSettingsService.updatesExistingChocolateyPackages();
        return new ChocoOwnershipRule(updatesExisting);
    }

    public boolean owns(Machine machine, String packageId) {
        return ChocoOwnershipRule.owns(machine, packageId, softwareSettingsService::updatesExistingChocolateyPackages);
    }

    public List<String> owners(Collection<String> machineIds, String packageId) {
        if (isEmpty(machineIds)) {
            return List.of();
        }
        String tenantId = tenantIdProvider.getTenantId();
        ChocoOwnershipRule ownership = forCurrentTenant();
        List<Machine> machines = machineRepository.findByTenantIdAndMachineIdIn(tenantId, new HashSet<>(machineIds));
        Set<String> owners = machines.stream()
                .filter(machine -> ownership.owns(machine, packageId))
                .map(Machine::getMachineId)
                .collect(toSet());
        return machineIds.stream().filter(owners::contains).toList();
    }
}
