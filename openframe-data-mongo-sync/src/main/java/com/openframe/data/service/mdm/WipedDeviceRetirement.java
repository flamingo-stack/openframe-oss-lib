package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.mdm.WipedMachineRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class WipedDeviceRetirement {

    private static final Set<DeviceStatus> KEPT = EnumSet.of(DeviceStatus.ARCHIVED, DeviceStatus.DELETED);

    private final MachineRepository machines;
    private final WipedMachineRepository wipedMachines;
    private final FleetHostDeletionRequests fleetHostDeletionRequests;

    public void retire(String tenantId, String machineId, Instant wipedAt) {
        Optional<Machine> wiped = machines.findOnPrimaryByTenantIdAndMachineId(tenantId, machineId)
                .filter(machine -> wasWipedAt(machine, wipedAt));
        if (wiped.isEmpty()) {
            log.info("machineId={} tenantId={} is no longer the device wiped at {}", machineId, tenantId, wipedAt);
            return;
        }
        wiped.ifPresent(this::retire);
    }

    private static boolean wasWipedAt(Machine machine, Instant wipedAt) {
        return machine.isWiped() && wipedAt.equals(machine.getWipe().getWipedAt());
    }

    private void retire(Machine machine) {
        fleetHostDeletionRequests.request(machine);
        boolean written = wipedMachines.markWiped(machine.getTenantId(), machine.getMachineId(),
                machine.getWipe().getWipedAt(), KEPT);
        log.info("Device status of wiped machineId={} tenantId={} is {}", machine.getMachineId(),
                machine.getTenantId(), written ? DeviceStatus.WIPED : "kept");
    }
}
