package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceMdmStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import lombok.experimental.UtilityClass;

@UtilityClass
public class DeviceMdmStatuses {

    public static DeviceMdmStatus of(Machine machine) {
        boolean windows = machine.getOsType() == OsType.WINDOWS;
        if (!windows && !machine.isMac()) {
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
        if (state == null) {
            return windows ? DeviceMdmStatus.PENDING : DeviceMdmStatus.NOT_SUPPORTED;
        }
        return enrollmentStatusOf(state);
    }

    private static DeviceMdmStatus enrollmentStatusOf(DeviceMdmEnrollmentState state) {
        return switch (state) {
            case MANAGED -> DeviceMdmStatus.ENROLLED;
            case PENDING, UNENROLLED -> DeviceMdmStatus.PENDING;
            case NOT_SUPPORTED -> DeviceMdmStatus.NOT_SUPPORTED;
            case OTHER_MDM -> DeviceMdmStatus.OTHER_MDM;
            case ENROLLMENT_FAILED -> DeviceMdmStatus.ENROLLMENT_FAILED;
        };
    }
}
