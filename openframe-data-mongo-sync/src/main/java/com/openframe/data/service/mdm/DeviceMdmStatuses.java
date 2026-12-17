package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import lombok.experimental.UtilityClass;
import org.springframework.data.mongodb.core.query.Criteria;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@UtilityClass
public class DeviceMdmStatuses {

    private static final String OS_TYPE = "osType";
    private static final String WIPE_STATE = "wipe.state";
    private static final String LOCK_STATE = "lock.state";
    private static final String ENROLLMENT_STATE = "mdmEnrollment.state";
    private static final String LEAVING = "LEAVING";
    private static final String REMOVED = "REMOVED";
    private static final List<String> WIPE_STATES = List.of(DeviceWipeState.WIPED.name(),
            DeviceWipeState.WIPE_PENDING.name());
    private static final List<String> LOCK_STATES = List.of(DeviceLockState.LOCK_PENDING.name(),
            DeviceLockState.LOCKED.name());

    public static DeviceMdmStatus of(Machine machine) {
        if (machine.getOsType() != OsType.WINDOWS) {
            return DeviceMdmStatus.NOT_SUPPORTED;
        }
        if (machine.isWiped()) {
            return DeviceMdmStatus.WIPED;
        }
        if (machine.isWipePending()) {
            return DeviceMdmStatus.WIPE_PENDING;
        }
        if (machine.isLockPending()) {
            return DeviceMdmStatus.LOCK_PENDING;
        }
        if (machine.isLocked()) {
            return DeviceMdmStatus.LOCKED;
        }
        DeviceMdmEnrollment enrollment = machine.getMdmEnrollment();
        DeviceMdmEnrollmentState state = enrollment == null ? null : enrollment.getState();
        return enrollmentStatusOf(state);
    }

    public static Criteria in(DeviceMdmStatus status) {
        return switch (status) {
            case WIPED -> windowsWith(Criteria.where(WIPE_STATE).is(DeviceWipeState.WIPED.name()));
            case WIPE_PENDING -> windowsWith(Criteria.where(WIPE_STATE).is(DeviceWipeState.WIPE_PENDING.name()));
            case LOCK_PENDING -> windowsWith(noWipe(), Criteria.where(LOCK_STATE).is(DeviceLockState.LOCK_PENDING.name()));
            case LOCKED -> windowsWith(noWipe(), Criteria.where(LOCK_STATE).is(DeviceLockState.LOCKED.name()));
            case ENROLLED -> enrolledAs(DeviceMdmEnrollmentState.MANAGED.name());
            case PENDING -> enrolledAs(new Criteria().orOperator(
                    Criteria.where(ENROLLMENT_STATE).in(DeviceMdmEnrollmentState.PENDING.name(),
                            DeviceMdmEnrollmentState.UNENROLLED.name()),
                    Criteria.where(ENROLLMENT_STATE).isNull()));
            case LEAVING -> enrolledAs(LEAVING);
            case REMOVED -> enrolledAs(REMOVED);
            case OTHER_MDM -> enrolledAs(DeviceMdmEnrollmentState.OTHER_MDM.name());
            case ENROLLMENT_FAILED -> enrolledAs(DeviceMdmEnrollmentState.ENROLLMENT_FAILED.name());
            case NOT_SUPPORTED -> new Criteria().orOperator(Criteria.where(OS_TYPE).ne(OsType.WINDOWS.name()),
                    enrolledAs(DeviceMdmEnrollmentState.NOT_SUPPORTED.name()));
        };
    }

    private static DeviceMdmStatus enrollmentStatusOf(DeviceMdmEnrollmentState state) {
        if (state == null) {
            return DeviceMdmStatus.PENDING;
        }
        return switch (state) {
            case MANAGED -> DeviceMdmStatus.ENROLLED;
            case PENDING, UNENROLLED -> DeviceMdmStatus.PENDING;
            case NOT_SUPPORTED -> DeviceMdmStatus.NOT_SUPPORTED;
            case OTHER_MDM -> DeviceMdmStatus.OTHER_MDM;
            case ENROLLMENT_FAILED -> DeviceMdmStatus.ENROLLMENT_FAILED;
        };
    }

    private static Criteria enrolledAs(String enrollmentState) {
        return enrolledAs(Criteria.where(ENROLLMENT_STATE).is(enrollmentState));
    }

    private static Criteria enrolledAs(Criteria enrollment) {
        return windowsWith(noWipe(), Criteria.where(LOCK_STATE).nin(LOCK_STATES), enrollment);
    }

    private static Criteria noWipe() {
        return Criteria.where(WIPE_STATE).nin(WIPE_STATES);
    }

    private static Criteria windowsWith(Criteria... conditions) {
        List<Criteria> all = new ArrayList<>();
        all.add(Criteria.where(OS_TYPE).is(OsType.WINDOWS.name()));
        all.addAll(Arrays.asList(conditions));
        return new Criteria().andOperator(all);
    }
}
