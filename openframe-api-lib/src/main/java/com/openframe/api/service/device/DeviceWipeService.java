package com.openframe.api.service.device;

import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.service.mdm.DeviceWipeRecorder;
import com.openframe.sdk.fleetmdm.model.WindowsWipeType;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.DEVICE_WIPE;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

@Service
@Validated
@RequiredArgsConstructor
public class DeviceWipeService {

    private final FleetDeviceRequests fleetDeviceRequests;
    private final DeviceWipeRecorder deviceWipeRecorder;

    // TODO(CU-17tkuw6a582): mdm.wipe and WIPE in mdm.actions, once Machine.mdm is served
    @Audited(action = DEVICE_WIPE, targetId = "#machineId", storeIfUnchanged = true)
    public Machine wipeWindowsDevice(@NotBlank String machineId, @NotBlank String confirmation, @NotBlank String requestedBy) {
        Machine machine = fleetDeviceRequests.requireManagedWindowsDevice(machineId, "Only a managed Windows device can be wiped");
        String typedName = confirmation.strip();
        if (!isNameOf(machine, typedName)) {
            throw new BadRequestException("The confirmation does not match the device's name");
        }
        DeviceWipe wipe = pendingWipe(requestedBy);
        return fleetDeviceRequests.send(machineId, wipe, deviceWipeRecorder,
                (fleet, hostId) -> fleet.wipeHost(hostId, WindowsWipeType.DO_WIPE_PROTECTED));
    }

    private static DeviceWipe pendingWipe(String requestedBy) {
        String requestId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        return DeviceWipe.builder()
                .requestId(requestId)
                .state(DeviceWipeState.WIPE_PENDING)
                .requestedBy(requestedBy)
                .requestedAt(now)
                .build();
    }

    private static boolean isNameOf(Machine machine, String confirmation) {
        return Stream.of(machine.getNickname(), machine.getDisplayName(), machine.getHostname())
                .filter(name -> isNotBlank(name))
                .anyMatch(name -> name.strip().equals(confirmation));
    }
}
