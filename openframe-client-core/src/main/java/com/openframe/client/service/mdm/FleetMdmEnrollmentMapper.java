package com.openframe.client.service.mdm;

import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.MdmNotSupportedReason;
import com.openframe.sdk.fleetmdm.model.Host;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.regex.Pattern;

import static org.apache.commons.lang3.StringUtils.startsWith;
import static org.apache.commons.lang3.StringUtils.trimToNull;

@Component
public class FleetMdmEnrollmentMapper {

    private static final Pattern WINDOWS_SERVER = Pattern.compile("\\bServer\\b");
    private static final Pattern WINDOWS_HOME = Pattern.compile("\\bHome\\b");
    private static final String ENROLLMENT_STATUS_ON_PREFIX = "On";
    private static final String ENROLLMENT_STATUS_PENDING = "Pending";

    public DeviceMdmEnrollment next(DeviceMdmEnrollment previous, Host host, Instant now) {
        DeviceMdmEnrollment known = previous == null ? new DeviceMdmEnrollment() : previous;
        String osVersion = host.getOsVersion();
        MdmNotSupportedReason notSupported = notSupportedReason(osVersion);
        if (notSupported != null) {
            return notSupported(notSupported);
        }
        Host.Mdm mdm = host.getMdm();
        if (isManagedByThisFleet(mdm)) {
            return managed(known, now);
        }
        if (isEnrolled(mdm)) {
            return otherMdm(known, mdm.name());
        }
        if (!isPending(mdm) && wasManaged(known)) {
            return unenrolled(known, now);
        }
        return pending(known);
    }

    private static MdmNotSupportedReason notSupportedReason(String osVersion) {
        if (osVersion == null) {
            return null;
        }
        if (WINDOWS_SERVER.matcher(osVersion).find()) {
            return MdmNotSupportedReason.WINDOWS_SERVER;
        }
        if (WINDOWS_HOME.matcher(osVersion).find()) {
            return MdmNotSupportedReason.WINDOWS_HOME;
        }
        return null;
    }

    private static boolean isManagedByThisFleet(Host.Mdm mdm) {
        return isEnrolled(mdm) && Boolean.TRUE.equals(mdm.connectedToFleet());
    }

    private static boolean isEnrolled(Host.Mdm mdm) {
        return mdm != null && startsWith(mdm.enrollmentStatus(), ENROLLMENT_STATUS_ON_PREFIX);
    }

    private static boolean isPending(Host.Mdm mdm) {
        return mdm != null && ENROLLMENT_STATUS_PENDING.equals(mdm.enrollmentStatus());
    }

    private static boolean wasManaged(DeviceMdmEnrollment known) {
        DeviceMdmEnrollmentState state = known.getState();
        return state == DeviceMdmEnrollmentState.MANAGED || state == DeviceMdmEnrollmentState.UNENROLLED
                || known.getEnrolledAt() != null;
    }

    private static boolean isStillTheSameEnrollment(DeviceMdmEnrollment known) {
        DeviceMdmEnrollmentState state = known.getState();
        boolean managedOrBriefPending = state == DeviceMdmEnrollmentState.MANAGED
                || state == DeviceMdmEnrollmentState.PENDING;
        return managedOrBriefPending && known.getEnrolledAt() != null && known.getUnenrolledAt() == null;
    }

    private static DeviceMdmEnrollment managed(DeviceMdmEnrollment known, Instant now) {
        Instant enrolledAt = isStillTheSameEnrollment(known) ? known.getEnrolledAt() : now;
        return DeviceMdmEnrollment.builder()
                .state(DeviceMdmEnrollmentState.MANAGED)
                .enrolledAt(enrolledAt)
                .build();
    }

    private static DeviceMdmEnrollment unenrolled(DeviceMdmEnrollment known, Instant now) {
        Instant unenrolledAt = known.getUnenrolledAt() == null ? now : known.getUnenrolledAt();
        return DeviceMdmEnrollment.builder()
                .state(DeviceMdmEnrollmentState.UNENROLLED)
                .enrolledAt(known.getEnrolledAt())
                .unenrolledAt(unenrolledAt)
                .build();
    }

    private static DeviceMdmEnrollment otherMdm(DeviceMdmEnrollment known, String name) {
        String otherMdmName = trimToNull(name);
        return DeviceMdmEnrollment.builder()
                .state(DeviceMdmEnrollmentState.OTHER_MDM)
                .otherMdmName(otherMdmName)
                .enrolledAt(known.getEnrolledAt())
                .unenrolledAt(known.getUnenrolledAt())
                .build();
    }

    private static DeviceMdmEnrollment notSupported(MdmNotSupportedReason reason) {
        return DeviceMdmEnrollment.builder()
                .state(DeviceMdmEnrollmentState.NOT_SUPPORTED)
                .notSupportedReason(reason)
                .build();
    }

    private static DeviceMdmEnrollment pending(DeviceMdmEnrollment known) {
        return DeviceMdmEnrollment.builder()
                .state(DeviceMdmEnrollmentState.PENDING)
                .enrolledAt(known.getEnrolledAt())
                .unenrolledAt(known.getUnenrolledAt())
                .build();
    }
}
