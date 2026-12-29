package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.RecoveryKey;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.mdm.MdmDeviceEventRecorder;
import com.openframe.sdk.fleetmdm.exception.FleetMdmNotFoundException;
import com.openframe.sdk.fleetmdm.model.HostEncryptionKey;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;

import static com.openframe.data.document.audit.AuditAction.DEVICE_RECOVERY_KEY_VIEW;
import static com.openframe.data.service.machine.MachineFields.RECOVERY_KEY_LAST_VIEWED_AT;
import static com.openframe.data.service.machine.MachineFields.RECOVERY_KEY_LAST_VIEWED_BY;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class RecoveryKeyService {

    // Only the system drive is encrypted.
    private static final String WINDOWS_SYSTEM_DRIVE = "C:";
    private static final String MAC_SYSTEM_DRIVE = "/";

    private final DeviceService deviceService;
    private final FleetHostIdResolver fleetHostIdResolver;
    private final FleetMdmClientProvider fleetMdmClientProvider;
    private final MachineWriter machineWriter;
    private final MdmDeviceEventRecorder mdmDeviceEventRecorder;

    @Audited(action = DEVICE_RECOVERY_KEY_VIEW, targetId = "#machineId")
    public RecoveryKey revealRecoveryKey(@NotBlank String machineId, @NotBlank String viewedBy) {
        Machine machine = deviceService.getByMachineId(machineId);
        boolean mac = machine.isMac();
        boolean windows = machine.getOsType() == OsType.WINDOWS;
        if (!windows && !mac) {
            throw new BadRequestException("Only a Windows PC or a Mac has a recovery key in OpenFrame");
        }
        if (machine.isWiped()) {
            throw new BadRequestException("The device was wiped: the wipe erased the drive its recovery key opened");
        }
        long hostId = fleetHostIdResolver.resolve(machineId);
        HostEncryptionKey stored = readKey(hostId);
        String storedKey = stored.key();
        String recoveryScreenKey = mac ? storedKey.strip() : bitLockerRecoveryScreenKey(storedKey);
        String drive = mac ? MAC_SYSTEM_DRIVE : WINDOWS_SYSTEM_DRIVE;
        recordViewed(machine, viewedBy);
        log.info("Recovery key revealed for machineId={}, Fleet host {}", machineId, hostId);
        return RecoveryKey.builder()
                .machineId(machineId)
                .key(recoveryScreenKey)
                .keyProtectorId(stored.keyProtectorId())
                .drive(drive)
                .storedAt(stored.storedAt())
                .build();
    }

    private static String bitLockerRecoveryScreenKey(String storedKey) {
        BitLockerRecoveryPassword password = BitLockerRecoveryPassword.parse(storedKey);
        return password.asOnRecoveryScreen();
    }

    private void recordViewed(Machine machine, String viewedBy) {
        Instant viewedAt = Instant.now();
        String machineId = machine.getMachineId();
        MachineUpdate lastViewed = machineUpdate()
                .set(RECOVERY_KEY_LAST_VIEWED_AT, viewedAt)
                .set(RECOVERY_KEY_LAST_VIEWED_BY, viewedBy);
        machineWriter.update(machineId, lastViewed);
        mdmDeviceEventRecorder.recordView(machine, MdmDeviceEventType.RECOVERY_KEY_VIEWED, viewedBy, viewedAt);
    }

    private HostEncryptionKey readKey(long hostId) {
        try {
            return fleetMdmClientProvider.client().getHostEncryptionKey(hostId);
        } catch (FleetMdmNotFoundException missing) {
            throw new NotFoundException("OpenFrame holds no recovery key for this device");
        }
    }
}
