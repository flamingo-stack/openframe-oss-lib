package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.machine.MachineWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

import static com.openframe.data.service.machine.MachineFields.STATUS;
import static com.openframe.data.service.machine.MachineFields.WIPE_STATE;
import static com.openframe.data.service.machine.MachineFields.WIPE_WIPED_AT;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

@Slf4j
@Service
@RequiredArgsConstructor
public class WipedDeviceRetirement {

    private static final String TENANT_ID = "tenantId";
    private static final Set<DeviceStatus> KEPT = EnumSet.of(DeviceStatus.ARCHIVED, DeviceStatus.DELETED);

    private final MachineRepository machines;
    private final MachineWriter machineWriter;
    private final FleetHostDeletionRequests fleetHostDeletionRequests;

    public void retire(String tenantId, String machineId, Instant wipedAt) {
        machines.findOnPrimaryByTenantIdAndMachineId(tenantId, machineId)
                .filter(machine -> wasWipedAt(machine, wipedAt))
                .ifPresentOrElse(this::retire,
                        () -> log.info("machineId={} tenantId={} is no longer the device wiped at {}", machineId,
                                tenantId, wipedAt));
    }

    private static boolean wasWipedAt(Machine machine, Instant wipedAt) {
        return machine.isWiped() && wipedAt.equals(machine.getWipe().getWipedAt());
    }

    private void retire(Machine machine) {
        fleetHostDeletionRequests.request(machine);
        String machineId = machine.getMachineId();
        Criteria stillWiped = Criteria.where(TENANT_ID).is(machine.getTenantId())
                .and(WIPE_STATE.path()).is(DeviceWipeState.WIPED)
                .and(WIPE_WIPED_AT.path()).is(machine.getWipe().getWipedAt())
                .and(STATUS.path()).nin(KEPT);
        machineWriter.update(machineId, stillWiped, machineUpdate().set(STATUS, DeviceStatus.WIPED))
                .ifPresentOrElse(
                        written -> log.info("Device status of machineId={} tenantId={} is WIPED", machineId,
                                machine.getTenantId()),
                        () -> log.info("Wiped machineId={} tenantId={} keeps its device status", machineId,
                                machine.getTenantId()));
    }
}
