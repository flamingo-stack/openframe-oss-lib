package com.openframe.api.dto.device.mdm;

import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceWipe;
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
    private DeviceLock lock;
    private DeviceWipe wipe;
    private Instant enrolledAt;
    private Instant unenrolledAt;
    // TODO(CU-17tkuw6av90): the PC's profiles, once profiles are stored
    @Builder.Default
    private List<Object> profiles = List.of();
}
