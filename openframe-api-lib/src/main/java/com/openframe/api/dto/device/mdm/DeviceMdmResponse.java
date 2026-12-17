package com.openframe.api.dto.device.mdm;

import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.DiskEncryptionState;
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
    private DeviceMdmStatus status;
    private MdmEnrollmentState state;
    private MdmPlatform platform;
    private MdmNotSupportedReason notSupportedReason;
    private String otherMdmName;
    private List<MdmDeviceActionAvailability> actions;
    private LockResponse lock;
    private WipeResponse wipe;
    private DiskEncryptionResponse diskEncryption;
    private Instant enrolledAt;
    private Instant unenrolledAt;
    private String enrollmentError;
    private Instant lastCheckInAt;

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
        private Instant failedAt;
        private String error;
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
        private Instant failedAt;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DiskEncryptionResponse {
        private DiskEncryptionState state;
        private Boolean bitLockerOn;
        private String error;
        private String drive;
        @Builder.Default
        private List<String> protectors = List.of();
        private String keyProtectorId;
        private boolean recoveryKeyStored;
        private Instant recoveryKeyStoredAt;
        private Instant recoveryKeyLastViewedAt;
        private String recoveryKeyLastViewedByUserId;
        private String incidentId;
        private Instant updatedAt;
    }
}
