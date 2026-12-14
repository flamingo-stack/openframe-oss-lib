package com.openframe.api.mapper;

import com.openframe.api.dto.device.mdm.DeviceMdmResponse.LockResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.WipeResponse;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceWipe;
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
                .build();
    }
}
