package com.openframe.data.document.device;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class DeviceMdmEnrollment {
    private DeviceMdmEnrollmentState state;
    private MdmNotSupportedReason notSupportedReason;
    private String otherMdmName;
    // When OpenFrame first saw the PC managed by its Fleet, and when it saw it leave
    private Instant enrolledAt;
    private Instant unenrolledAt;
    private String enrollmentError;
    private Instant lastCheckInAt;
    // Fleet's updated_at of the MDM row this was written from; an older row changes nothing
    private Instant fleetUpdatedAt;

    public boolean isManaged() {
        return state == DeviceMdmEnrollmentState.MANAGED;
    }
}
