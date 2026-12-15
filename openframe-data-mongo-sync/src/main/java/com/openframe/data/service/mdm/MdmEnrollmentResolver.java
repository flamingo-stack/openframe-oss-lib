package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.MdmNotSupportedReason;
import com.openframe.data.document.device.mdm.HostMdmFacts;

import java.time.Instant;
import java.util.Locale;

import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.trimToNull;

final class MdmEnrollmentResolver {

    // Fleet's name for itself in the host's MDM report
    static final String FLEET_MDM_NAME = "Fleet";
    // Every Windows Home EditionID starts with Core: Core, CoreN, CoreSingleLanguage, CoreCountrySpecific
    private static final String HOME_EDITION_PREFIX = "core";

    private MdmEnrollmentResolver() {
    }

    static DeviceMdmEnrollment resolve(HostMdmFacts facts, DeviceMdmEnrollment previous) {
        DeviceMdmEnrollment current = previous == null ? new DeviceMdmEnrollment() : previous;
        DeviceMdmEnrollmentState previousState = current.getState();
        DeviceMdmEnrollmentState state = stateOf(facts, previousState);
        boolean managed = state == DeviceMdmEnrollmentState.MANAGED;
        boolean wasManaged = current.isManaged();
        Instant at = facts.getFleetUpdatedAt();
        Instant enrolledAt = managed && !wasManaged ? at : current.getEnrolledAt();
        Instant previousUnenrolledAt = current.getUnenrolledAt();
        Instant unenrolledAt = unenrolledAt(managed, wasManaged, at, previousUnenrolledAt);
        MdmNotSupportedReason notSupportedReason = notSupportedReasonOf(facts, state);
        String otherMdmName = state == DeviceMdmEnrollmentState.OTHER_MDM ? otherMdmNameOf(facts) : null;
        String enrollmentError = state == DeviceMdmEnrollmentState.ENROLLMENT_FAILED ? facts.getEnrollError() : null;
        return DeviceMdmEnrollment.builder()
                .state(state)
                .notSupportedReason(notSupportedReason)
                .otherMdmName(otherMdmName)
                .enrollmentError(enrollmentError)
                .enrolledAt(enrolledAt)
                .unenrolledAt(unenrolledAt)
                .lastCheckInAt(facts.getLastCheckInAt())
                .fleetUpdatedAt(at)
                .build();
    }

    private static DeviceMdmEnrollmentState stateOf(HostMdmFacts facts, DeviceMdmEnrollmentState previous) {
        if (isServer(facts) || isHome(facts)) {
            return DeviceMdmEnrollmentState.NOT_SUPPORTED;
        }
        Boolean enrolled = facts.getEnrolled();
        if (Boolean.TRUE.equals(enrolled)) {
            String mdmName = facts.getMdmName();
            return FLEET_MDM_NAME.equals(mdmName)
                    ? DeviceMdmEnrollmentState.MANAGED
                    : DeviceMdmEnrollmentState.OTHER_MDM;
        }
        String enrollError = facts.getEnrollError();
        if (!isBlank(enrollError)) {
            return DeviceMdmEnrollmentState.ENROLLMENT_FAILED;
        }
        boolean wasEnrolled = previous == DeviceMdmEnrollmentState.MANAGED
                || previous == DeviceMdmEnrollmentState.UNENROLLED;
        return wasEnrolled ? DeviceMdmEnrollmentState.UNENROLLED : DeviceMdmEnrollmentState.PENDING;
    }

    private static MdmNotSupportedReason notSupportedReasonOf(HostMdmFacts facts, DeviceMdmEnrollmentState state) {
        if (state != DeviceMdmEnrollmentState.NOT_SUPPORTED) {
            return null;
        }
        return isServer(facts) ? MdmNotSupportedReason.WINDOWS_SERVER : MdmNotSupportedReason.WINDOWS_HOME;
    }

    private static String otherMdmNameOf(HostMdmFacts facts) {
        String mdmName = facts.getMdmName();
        return trimToNull(mdmName);
    }

    private static Instant unenrolledAt(boolean managed, boolean wasManaged, Instant at, Instant previous) {
        if (managed) {
            return null;
        }
        return wasManaged ? at : previous;
    }

    private static boolean isServer(HostMdmFacts facts) {
        Boolean server = facts.getServer();
        return Boolean.TRUE.equals(server);
    }

    private static boolean isHome(HostMdmFacts facts) {
        String editionId = facts.getEditionId();
        if (isBlank(editionId)) {
            return false;
        }
        String normalized = editionId.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith(HOME_EDITION_PREFIX);
    }
}
