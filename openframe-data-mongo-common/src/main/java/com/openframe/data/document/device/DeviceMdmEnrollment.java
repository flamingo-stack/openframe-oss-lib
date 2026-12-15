package com.openframe.data.document.device;

import com.openframe.data.document.device.mdm.HostMdmFacts;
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

    public DeviceMdmEnrollment after(HostMdmFacts facts) {
        DeviceMdmEnrollmentState next = stateAfter(facts);
        boolean managed = next == DeviceMdmEnrollmentState.MANAGED;
        Instant at = facts.getFleetUpdatedAt();
        return DeviceMdmEnrollment.builder()
                .state(next)
                .notSupportedReason(facts.notSupportedReason().orElse(null))
                .otherMdmName(next == DeviceMdmEnrollmentState.OTHER_MDM ? facts.otherMdmName().orElse(null) : null)
                .enrollmentError(next == DeviceMdmEnrollmentState.ENROLLMENT_FAILED
                        ? facts.enrollmentError().orElse(null) : null)
                .enrolledAt(managed && !isManaged() ? at : enrolledAt)
                .unenrolledAt(unenrolledAtAfter(managed, at))
                .lastCheckInAt(facts.getLastCheckInAt())
                .fleetUpdatedAt(at)
                .build();
    }

    private DeviceMdmEnrollmentState stateAfter(HostMdmFacts facts) {
        if (facts.notSupportedReason().isPresent()) {
            return DeviceMdmEnrollmentState.NOT_SUPPORTED;
        }
        if (facts.managedByFleet()) {
            return DeviceMdmEnrollmentState.MANAGED;
        }
        if (facts.managedByAnotherMdm()) {
            return DeviceMdmEnrollmentState.OTHER_MDM;
        }
        if (facts.enrollmentError().isPresent()) {
            return DeviceMdmEnrollmentState.ENROLLMENT_FAILED;
        }
        boolean wasEnrolled = state == DeviceMdmEnrollmentState.MANAGED || state == DeviceMdmEnrollmentState.UNENROLLED;
        return wasEnrolled ? DeviceMdmEnrollmentState.UNENROLLED : DeviceMdmEnrollmentState.PENDING;
    }

    private Instant unenrolledAtAfter(boolean managed, Instant at) {
        if (managed) {
            return null;
        }
        return isManaged() ? at : unenrolledAt;
    }
}
