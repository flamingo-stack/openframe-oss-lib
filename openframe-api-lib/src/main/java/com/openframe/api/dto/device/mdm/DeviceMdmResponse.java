package com.openframe.api.dto.device.mdm;

import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.MdmNotSupportedReason;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeviceMdmResponse {
    private MdmStatus status;
    private MdmEnrollmentState state;
    private MdmPlatform platform;
    private MdmNotSupportedReason notSupportedReason;
    private String otherMdmName;
    private List<MdmDeviceActionAvailability> actions;
    private LockResponse lock;
    private WipeResponse wipe;
    private Instant enrolledAt;
    private Instant unenrolledAt;
    // TODO(CU-17tkuw6av90): the PC's profiles, once profiles are stored
    @Builder.Default
    private List<Object> profiles = List.of();

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LockResponse {
        private DeviceLockState state;
        private String message;
        private String requestedBy;
        private Instant requestedAt;
        private Instant lockedAt;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WipeResponse {
        private DeviceWipeState state;
        private String error;
        private String requestedBy;
        private Instant requestedAt;
        private Instant wipedAt;
    }
}
