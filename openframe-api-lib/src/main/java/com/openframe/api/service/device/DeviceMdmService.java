package com.openframe.api.service.device;

import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.dto.device.mdm.MdmActionUnavailableReason;
import com.openframe.api.dto.device.mdm.MdmDeviceAction;
import com.openframe.api.dto.device.mdm.MdmDeviceActionAvailability;
import com.openframe.api.dto.device.mdm.MdmEnrollmentState;
import com.openframe.api.dto.device.mdm.MdmPlatform;
import com.openframe.api.dto.device.mdm.MdmStatus;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class DeviceMdmService {

    // TODO(CU-17tkuw6a8d9): UNLOCK and VIEW_RECOVERY_KEY, and NOT_ENCRYPTED for LOCK, once the recovery key is served
    private static final List<MdmDeviceAction> MENU = List.of(MdmDeviceAction.LOCK, MdmDeviceAction.WIPE);

    public DeviceMdmResponse mdmOf(Machine machine) {
        if (machine.getOsType() != OsType.WINDOWS) {
            return null;
        }
        DeviceMdmEnrollment enrollment = machine.getMdmEnrollment() == null
                ? new DeviceMdmEnrollment()
                : machine.getMdmEnrollment();
        DeviceLock lock = machine.getLock();
        DeviceWipe wipe = machine.getWipe();
        MdmEnrollmentState state = stateOf(enrollment, wipe);
        MdmStatus status = statusOf(state, lock, wipe);
        MdmActionUnavailableReason blocked = blockingReason(state, lock, wipe);
        List<MdmDeviceActionAvailability> actions = actions(blocked);
        return DeviceMdmResponse.builder()
                .status(status)
                .state(state)
                .platform(MdmPlatform.WINDOWS)
                .notSupportedReason(enrollment.getNotSupportedReason())
                .otherMdmName(enrollment.getOtherMdmName())
                .actions(actions)
                .lock(lock)
                .wipe(wipe)
                .enrolledAt(enrollment.getEnrolledAt())
                .unenrolledAt(enrollment.getUnenrolledAt())
                .build();
    }

    private static MdmEnrollmentState stateOf(DeviceMdmEnrollment enrollment, DeviceWipe wipe) {
        if (isWiped(wipe)) {
            return MdmEnrollmentState.WIPED;
        }
        if (enrollment.getState() == null) {
            return MdmEnrollmentState.PENDING;
        }
        return switch (enrollment.getState()) {
            case MANAGED -> MdmEnrollmentState.MANAGED;
            case PENDING -> MdmEnrollmentState.PENDING;
            case UNENROLLED -> MdmEnrollmentState.UNENROLLED;
            case NOT_SUPPORTED -> MdmEnrollmentState.NOT_SUPPORTED;
            case OTHER_MDM -> MdmEnrollmentState.OTHER_MDM;
        };
    }

    private static MdmStatus statusOf(MdmEnrollmentState state, DeviceLock lock, DeviceWipe wipe) {
        if (state == MdmEnrollmentState.WIPED) {
            return MdmStatus.WIPED;
        }
        if (isWipePending(wipe)) {
            return MdmStatus.WIPE_PENDING;
        }
        if (isLockPending(lock)) {
            return MdmStatus.LOCK_PENDING;
        }
        if (isLocked(lock)) {
            return MdmStatus.LOCKED;
        }
        return switch (state) {
            case MANAGED -> MdmStatus.ENROLLED;
            case PENDING, UNENROLLED -> MdmStatus.PENDING;
            case NOT_SUPPORTED -> MdmStatus.NOT_SUPPORTED;
            case OTHER_MDM -> MdmStatus.OTHER_MDM;
            case WIPED -> MdmStatus.WIPED;
        };
    }

    private static MdmActionUnavailableReason blockingReason(MdmEnrollmentState state, DeviceLock lock, DeviceWipe wipe) {
        if (state == MdmEnrollmentState.WIPED) {
            return MdmActionUnavailableReason.WIPED;
        }
        if (state != MdmEnrollmentState.MANAGED) {
            return MdmActionUnavailableReason.NOT_IN_MDM;
        }
        if (isWipePending(wipe) || isLockPending(lock)) {
            return MdmActionUnavailableReason.ACTION_PENDING;
        }
        if (isLocked(lock)) {
            return MdmActionUnavailableReason.LOCKED;
        }
        return null;
    }

    private static List<MdmDeviceActionAvailability> actions(MdmActionUnavailableReason blocked) {
        boolean available = blocked == null;
        return MENU.stream()
                .map(action -> new MdmDeviceActionAvailability(action, available, blocked))
                .toList();
    }

    private static boolean isWiped(DeviceWipe wipe) {
        return wipe != null && wipe.getState() == DeviceWipeState.WIPED;
    }

    private static boolean isWipePending(DeviceWipe wipe) {
        return wipe != null && wipe.getState() == DeviceWipeState.WIPE_PENDING;
    }

    private static boolean isLockPending(DeviceLock lock) {
        return lock != null && lock.getState() == DeviceLockState.LOCK_PENDING;
    }

    private static boolean isLocked(DeviceLock lock) {
        return lock != null && lock.getState() == DeviceLockState.LOCKED;
    }
}
