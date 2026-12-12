package com.openframe.api.service.device;

import com.openframe.audit.Audited;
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

    static final String DEFAULT_LOCK_SCREEN_MESSAGE =
            "This device was locked by your IT provider. Contact them for the BitLocker recovery key to unlock it.";

    private final FleetDeviceRequests fleetDeviceRequests;
    private final DeviceLockRecorder deviceLockRecorder;

    @Audited(action = DEVICE_LOCK, targetId = "#machineId", storeIfUnchanged = true)
    public Machine lockWindowsDevice(@NotBlank String machineId, @NotBlank String requestedBy) {
        fleetDeviceRequests.requireManagedWindowsDevice(machineId, "Only a managed Windows device can be locked");
        DeviceLock lock = pendingLock(requestedBy);
        return fleetDeviceRequests.send(machineId, lock, deviceLockRecorder,
                (fleet, hostId) -> fleet.lockHost(hostId, DEFAULT_LOCK_SCREEN_MESSAGE));
    }

    private static DeviceLock pendingLock(String requestedBy) {
        String requestId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        return DeviceLock.builder()
                .requestId(requestId)
                .state(DeviceLockState.LOCK_PENDING)
                .message(DEFAULT_LOCK_SCREEN_MESSAGE)
                .requestedBy(requestedBy)
                .requestedAt(now)
                .build();
    }
}
