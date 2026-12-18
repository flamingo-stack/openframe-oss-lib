package com.openframe.data.service.rmm.software;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.chocolatey.MachineChocolatey;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.function.BooleanSupplier;

@RequiredArgsConstructor
public class ChocoOwnershipRule {

    private final boolean updatesExistingPackages;

    public boolean owns(Machine machine, String packageId) {
        return owns(machine, packageId, () -> updatesExistingPackages);
    }

    static boolean owns(Machine machine, String packageId, BooleanSupplier updatesExistingPackages) {
        if (!PackageManagerAvailability.hasManagedChocolatey(machine)) {
            return false;
        }
        MachineChocolatey chocolatey = machine.getChocolatey();
        return lists(chocolatey.getPackages(), packageId)
                || (lists(chocolatey.getExistingPackages(), packageId) && updatesExistingPackages.getAsBoolean());
    }

    private static boolean lists(List<String> packageIds, String packageId) {
        return packageIds != null && packageId != null && packageIds.stream().anyMatch(packageId::equalsIgnoreCase);
    }
}
