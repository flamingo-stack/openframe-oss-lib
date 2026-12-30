package com.openframe.api.service.mdm;

import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.service.mdm.DeviceLockRecorder;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.util.UUID;

import static com.openframe.data.document.audit.AuditAction.DEVICE_LOCK;

@Service
@Validated
@RequiredArgsConstructor
public class DeviceLockService {

    private final FleetDeviceRequests fleetDeviceRequests;
    private final DeviceLockRecorder deviceLockRecorder;
    private final LockScreenMessageService lockScreenMessageService;

    @Audited(action = DEVICE_LOCK, targetId = "#machineId")
    public Machine lockWindowsDevice(@NotBlank String machineId, @NotBlank String requestedBy) {
        Machine machine = fleetDeviceRequests.requireManagedWindowsDevice(machineId,
                "Only a managed Windows device can be locked");
        if (machine.isBitLockerReportedOff()) {
            throw new BadRequestException("The PC can't be locked: BitLocker isn't protecting its system drive");
        }
        return lock(machine, requestedBy);
    }

    @Audited(action = DEVICE_LOCK, targetId = "#machineId")
    public Machine lockMacDevice(@NotBlank String machineId, @NotBlank String requestedBy) {
        Machine machine = fleetDeviceRequests.requireManagedMac(machineId, "Only a managed Mac can be locked");
        return lock(machine, requestedBy);
    }

    private Machine lock(Machine machine, String requestedBy) {
        String machineId = machine.getMachineId();
        String message = lockScreenMessageService.lockScreenMessageOf(machine);
        DeviceLock lock = pendingLock(requestedBy, message);
        return fleetDeviceRequests.send(machineId, lock, deviceLockRecorder,
                (fleet, hostId) -> fleet.lockHost(hostId, message));
    }

    private static DeviceLock pendingLock(String requestedBy, String message) {
        String requestId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        return DeviceLock.builder()
                .requestId(requestId)
                .state(DeviceLockState.LOCK_PENDING)
                .message(message)
                .requestedBy(requestedBy)
                .requestedAt(now)
                .build();
    }
}
