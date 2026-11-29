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
public class DeviceWipe {
    // names this request, so that a later one is not mistaken for it
    private String requestId;
    private DeviceWipeState state;
    private String requestedBy;
    private Instant requestedAt;
    private Instant wipedAt;
    private String error;
}
