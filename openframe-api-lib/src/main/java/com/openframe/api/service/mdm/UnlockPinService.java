package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.UnlockPin;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.service.mdm.MdmDeviceEventRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.model.HostUnlockPin;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;

import static com.openframe.data.document.audit.AuditAction.DEVICE_UNLOCK_PIN_VIEW;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class UnlockPinService {

    private final DeviceService deviceService;
    private final FleetHostIdResolver fleetHostIdResolver;
    private final FleetMdmClientProvider fleetMdmClientProvider;
    private final MdmDeviceEventRecorder mdmDeviceEventRecorder;

    @Audited(action = DEVICE_UNLOCK_PIN_VIEW, targetId = "#machineId")
    public UnlockPin revealUnlockPin(@NotBlank String machineId, @NotBlank String viewedBy) {
        Machine machine = deviceService.getByMachineId(machineId);
        if (!machine.isMac()) {
            throw new BadRequestException("Only a Mac is unlocked with a PIN");
        }
        if (machine.isWiped()) {
            throw new BadRequestException("The device was wiped: it has no lock to open");
        }
        long hostId = fleetHostIdResolver.resolve(machineId);
        FleetMdmClient fleet = fleetMdmClientProvider.client();
        HostUnlockPin unlockPin = fleet.getHostUnlockPin(hostId);
        Instant viewedAt = Instant.now();
        mdmDeviceEventRecorder.recordView(machine, MdmDeviceEventType.UNLOCK_PIN_VIEWED, viewedBy, viewedAt);
        log.info("Unlock PIN revealed for machineId={}, Fleet host {}", machineId, hostId);
        return UnlockPin.builder()
                .machineId(machineId)
                .pin(unlockPin.getPin())
                .build();
    }
}
