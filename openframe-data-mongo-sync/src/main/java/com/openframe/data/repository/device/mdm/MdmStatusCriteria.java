package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.rmm.script.OsType;
import lombok.experimental.UtilityClass;
import org.springframework.data.mongodb.core.query.Criteria;

import java.util.ArrayList;
import java.util.List;

@UtilityClass
public class MdmStatusCriteria {

    private static final String OS_TYPE = "osType";
    private static final String ENROLLMENT_STATE = "mdmEnrollment.state";
    private static final String WIPE_STATE = "wipe.state";
    private static final String LOCK_STATE = "lock.state";
    private static final List<String> MDM_PLATFORMS = List.of(OsType.WINDOWS.name(), OsType.MAC_OS.name());
    private static final List<String> WIPE_STATES = List.of(DeviceWipeState.WIPED.name(), DeviceWipeState.WIPE_PENDING.name());
    private static final List<String> LOCK_STATES = List.of(DeviceLockState.LOCK_PENDING.name(), DeviceLockState.LOCKED.name());

    public static Criteria in(DeviceMdmStatus status) {
        return switch (status) {
            case WIPED -> mdmPlatformWith(Criteria.where(WIPE_STATE).is(DeviceWipeState.WIPED.name()));
            case WIPE_PENDING -> mdmPlatformWith(Criteria.where(WIPE_STATE).is(DeviceWipeState.WIPE_PENDING.name()));
            case LOCK_PENDING -> mdmPlatformWith(noWipe(), Criteria.where(LOCK_STATE).is(DeviceLockState.LOCK_PENDING.name()));
            case LOCKED -> mdmPlatformWith(noWipe(), Criteria.where(LOCK_STATE).is(DeviceLockState.LOCKED.name()));
            case ENROLLED -> enrolledAs(DeviceMdmEnrollmentState.MANAGED);
            case PENDING -> new Criteria().orOperator(enrolledAs(DeviceMdmEnrollmentState.PENDING),
                    enrolledAs(DeviceMdmEnrollmentState.UNENROLLED), enrollmentUnknownOn(OsType.WINDOWS));
            case OTHER_MDM -> enrolledAs(DeviceMdmEnrollmentState.OTHER_MDM);
            case ENROLLMENT_FAILED -> enrolledAs(DeviceMdmEnrollmentState.ENROLLMENT_FAILED);
            case NOT_SUPPORTED -> new Criteria().orOperator(Criteria.where(OS_TYPE).nin(MDM_PLATFORMS),
                    enrolledAs(DeviceMdmEnrollmentState.NOT_SUPPORTED), enrollmentUnknownOn(OsType.MAC_OS));
        };
    }

    private static Criteria enrolledAs(DeviceMdmEnrollmentState state) {
        return mdmPlatformWith(noWipe(), noLock(), Criteria.where(ENROLLMENT_STATE).is(state.name()));
    }

    private static Criteria enrollmentUnknownOn(OsType osType) {
        return new Criteria().andOperator(Criteria.where(OS_TYPE).is(osType.name()), noWipe(), noLock(),
                Criteria.where(ENROLLMENT_STATE).isNull());
    }

    private static Criteria noWipe() {
        return Criteria.where(WIPE_STATE).nin(WIPE_STATES);
    }

    private static Criteria noLock() {
        return Criteria.where(LOCK_STATE).nin(LOCK_STATES);
    }

    private static Criteria mdmPlatformWith(Criteria... conditions) {
        List<Criteria> all = new ArrayList<>();
        all.add(Criteria.where(OS_TYPE).in(MDM_PLATFORMS));
        all.addAll(List.of(conditions));
        return new Criteria().andOperator(all);
    }
}
