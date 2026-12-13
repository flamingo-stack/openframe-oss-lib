package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.RecoveryKey;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.sdk.fleetmdm.exception.FleetMdmNotFoundException;
import com.openframe.sdk.fleetmdm.model.HostEncryptionKey;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import static com.openframe.data.document.audit.AuditAction.DEVICE_RECOVERY_KEY_VIEW;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class RecoveryKeyService {

    // fleetd encrypts only the system drive.
    private static final String SYSTEM_DRIVE = "C:";

    private final DeviceService deviceService;
    private final FleetHostIdResolver fleetHostIdResolver;
    private final FleetMdmClientProvider fleetMdmClientProvider;

    @Audited(action = DEVICE_RECOVERY_KEY_VIEW, targetId = "#machineId", everyRead = true)
    public RecoveryKey revealRecoveryKey(@NotBlank String machineId) {
        Machine machine = deviceService.getByMachineId(machineId);
        if (machine.getOsType() != OsType.WINDOWS) {
            throw new BadRequestException("Only a Windows device has a BitLocker recovery key in OpenFrame");
        }
        long hostId = fleetHostIdResolver.resolve(machineId);
        HostEncryptionKey stored = readKey(hostId);
        String storedKey = stored.key();
        BitLockerRecoveryPassword password = BitLockerRecoveryPassword.parse(storedKey);
        String recoveryScreenKey = password.asOnRecoveryScreen();
        log.info("BitLocker recovery key revealed for machineId={}, Fleet host {}", machineId, hostId);
        return RecoveryKey.builder()
                .machineId(machineId)
                .key(recoveryScreenKey)
                .keyProtectorId(stored.keyProtectorId())
                .drive(SYSTEM_DRIVE)
                .storedAt(stored.storedAt())
                .build();
    }

    private HostEncryptionKey readKey(long hostId) {
        try {
            return fleetMdmClientProvider.client().getHostEncryptionKey(hostId);
        } catch (FleetMdmNotFoundException missing) {
            throw new NotFoundException("OpenFrame holds no BitLocker recovery key for this device");
        }
    }
}
