package com.openframe.data.document.device;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeviceWipe implements MdmRequest {
    private String requestId;
    private DeviceWipeState state;
    private String requestedBy;
    private Instant requestedAt;
    private Instant wipedAt;
    private Instant failedAt;
    private String error;

    public boolean isPending() {
        return state == DeviceWipeState.WIPE_PENDING;
    }

    public boolean isWiped() {
        return state == DeviceWipeState.WIPED;
    }
}
