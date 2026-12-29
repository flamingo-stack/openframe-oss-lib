package com.openframe.api.service.mdm;

import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.service.mdm.DeviceWipeRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.model.WindowsWipeType;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.util.UUID;
import java.util.function.ObjLongConsumer;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.DEVICE_WIPE;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

@Service
@Validated
@RequiredArgsConstructor
public class DeviceWipeService {

    private final FleetDeviceRequests fleetDeviceRequests;
    private final DeviceWipeRecorder deviceWipeRecorder;

    @Audited(action = DEVICE_WIPE, targetId = "#machineId")
    public Machine wipeWindowsDevice(@NotBlank String machineId, @NotBlank String confirmation, @NotBlank String requestedBy) {
        Machine machine = fleetDeviceRequests.requireManagedWindowsDevice(machineId, "Only a managed Windows device can be wiped");
        return wipe(machine, confirmation, requestedBy,
                (fleet, hostId) -> fleet.wipeHost(hostId, WindowsWipeType.DO_WIPE_PROTECTED));
    }

    @Audited(action = DEVICE_WIPE, targetId = "#machineId")
    public Machine wipeMacDevice(@NotBlank String machineId, @NotBlank String confirmation, @NotBlank String requestedBy) {
        Machine machine = fleetDeviceRequests.requireManagedMac(machineId, "Only a managed Mac can be wiped");
        return wipe(machine, confirmation, requestedBy, FleetMdmClient::wipeMacHost);
    }

    private Machine wipe(Machine machine, String confirmation, String requestedBy, ObjLongConsumer<FleetMdmClient> fleetCall) {
        String typedName = confirmation.strip();
        if (!isNameOf(machine, typedName)) {
            throw new BadRequestException("The confirmation does not match the device's name");
        }
        DeviceWipe wipe = pendingWipe(requestedBy);
        String machineId = machine.getMachineId();
        return fleetDeviceRequests.send(machineId, wipe, deviceWipeRecorder, fleetCall);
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
