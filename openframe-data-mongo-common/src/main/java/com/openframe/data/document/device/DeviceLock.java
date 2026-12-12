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
public class DeviceLock implements MdmRequest {
    private String requestId;
    private DeviceLockState state;
    private String message;
    private String requestedBy;
    private Instant requestedAt;
    private Instant lockedAt;
}
