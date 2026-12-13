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

import java.util.regex.Pattern;

import static com.openframe.data.document.audit.AuditAction.DEVICE_RECOVERY_KEY_VIEW;

/**
 * Reads a Windows PC's BitLocker recovery key from Fleet when someone asks to see it. OpenFrame stores no key; every
 * view is audited.
 */
@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class RecoveryKeyService {

    private static final Pattern RECOVERY_SCREEN_FORMAT = Pattern.compile("\\d{6}(-\\d{6}){7}");
    private static final Pattern SPACES = Pattern.compile(" +");
    private static final Pattern DIGITS_ONLY = Pattern.compile("\\d{48}");
    private static final int DIGITS = 48;
    private static final int GROUP = 6;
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
        log.info("BitLocker recovery key revealed for machineId={}, Fleet host {}", machineId, hostId);
        String storedKey = stored.key();
        String recoveryScreenKey = asOnRecoveryScreen(storedKey, machineId);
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

    private static String asOnRecoveryScreen(String key, String machineId) {
        String dashed = SPACES.matcher(key.strip()).replaceAll("-");
        if (RECOVERY_SCREEN_FORMAT.matcher(dashed).matches()) {
            return dashed;
        }
        if (!DIGITS_ONLY.matcher(dashed).matches()) {
            throw new IllegalStateException("Fleet holds a recovery key that is not a BitLocker recovery password for machineId="
                    + machineId);
        }
        StringBuilder grouped = new StringBuilder(DIGITS + DIGITS / GROUP);
        for (int start = 0; start < DIGITS; start += GROUP) {
            if (start > 0) {
                grouped.append('-');
            }
            grouped.append(dashed, start, start + GROUP);
        }
        return grouped.toString();
    }
}
