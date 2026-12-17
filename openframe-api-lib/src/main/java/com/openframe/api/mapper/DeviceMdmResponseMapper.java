package com.openframe.api.mapper;

import com.openframe.api.dto.device.mdm.DeviceMdmResponse.DiskEncryptionResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.LockResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.WipeResponse;
import com.openframe.api.dto.mdm.DiskEncryptionDeviceStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.Machine;
import com.openframe.data.service.mdm.DiskEncryptionStates;
import org.springframework.stereotype.Component;

@Component
public class DeviceMdmResponseMapper {

    public LockResponse toLockResponse(DeviceLock lock) {
        if (lock == null) {
            return null;
        }
        return LockResponse.builder()
                .state(lock.getState())
                .message(lock.getMessage())
                .requestedBy(lock.getRequestedBy())
                .requestedAt(lock.getRequestedAt())
                .lockedAt(lock.getLockedAt())
                .failedAt(lock.getFailedAt())
                .error(lock.getError())
                .build();
    }

    public WipeResponse toWipeResponse(DeviceWipe wipe) {
        if (wipe == null) {
            return null;
        }
        return WipeResponse.builder()
                .state(wipe.getState())
                .error(wipe.getError())
                .requestedBy(wipe.getRequestedBy())
                .requestedAt(wipe.getRequestedAt())
                .wipedAt(wipe.getWipedAt())
                .failedAt(wipe.getFailedAt())
                .build();
    }

    public DiskEncryptionResponse toDiskEncryptionResponse(Machine machine) {
        DiskEncryptionResponse.DiskEncryptionResponseBuilder response = DiskEncryptionResponse.builder()
                .state(DiskEncryptionStates.of(machine))
                .error(DiskEncryptionStates.errorOf(machine).orElse(null))
                .updatedAt(DiskEncryptionStates.updatedAt(machine).orElse(null));
        DeviceDiskEncryption encryption = machine.getDiskEncryption();
        if (encryption != null) {
            response.bitLockerOn(encryption.getBitLockerOn())
                    .keyProtectorId(encryption.getKeyProtectorId())
                    .recoveryKeyStored(encryption.isRecoveryKeyStored())
                    .recoveryKeyStoredAt(encryption.getRecoveryKeyStoredAt())
                    .recoveryKeyLastViewedAt(encryption.getRecoveryKeyLastViewedAt())
                    .recoveryKeyLastViewedByUserId(encryption.getRecoveryKeyLastViewedBy());
        }
        return response.build();
    }

    public DiskEncryptionDeviceStatus toDiskEncryptionDeviceStatus(Machine machine) {
        return DiskEncryptionDeviceStatus.builder()
                .machineId(machine.getMachineId())
                .name(machine.deviceName())
                .organizationId(machine.getOrganizationId())
                .state(DiskEncryptionStates.of(machine))
                .error(DiskEncryptionStates.errorOf(machine).orElse(null))
                .updatedAt(DiskEncryptionStates.updatedAt(machine).orElse(null))
                .build();
    }
}
