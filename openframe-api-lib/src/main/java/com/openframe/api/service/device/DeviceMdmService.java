package com.openframe.api.service.device;

import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.LockResponse;
import com.openframe.api.dto.device.mdm.DeviceMdmResponse.WipeResponse;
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

    public boolean hasMdm(Machine machine) {
        return machine.getOsType() == OsType.WINDOWS;
    }

    public DeviceMdmResponse mdmOf(Machine machine) {
        if (!hasMdm(machine)) {
            throw new IllegalArgumentException("MDM is served only for Windows devices: " + machine.getMachineId());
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
        LockResponse lockResponse = lockResponseOf(lock);
        WipeResponse wipeResponse = wipeResponseOf(wipe);
        return DeviceMdmResponse.builder()
                .status(status)
                .state(state)
                .platform(MdmPlatform.WINDOWS)
                .notSupportedReason(enrollment.getNotSupportedReason())
                .otherMdmName(enrollment.getOtherMdmName())
                .actions(actions)
                .lock(lockResponse)
                .wipe(wipeResponse)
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

    private static LockResponse lockResponseOf(DeviceLock lock) {
        if (lock == null) {
            return null;
        }
        return LockResponse.builder()
                .state(lock.getState())
                .message(lock.getMessage())
                .requestedBy(lock.getRequestedBy())
                .requestedAt(lock.getRequestedAt())
                .lockedAt(lock.getLockedAt())
                .build();
    }

    private static WipeResponse wipeResponseOf(DeviceWipe wipe) {
        if (wipe == null) {
            return null;
        }
        return WipeResponse.builder()
                .state(wipe.getState())
                .error(wipe.getError())
                .requestedBy(wipe.getRequestedBy())
                .requestedAt(wipe.getRequestedAt())
                .wipedAt(wipe.getWipedAt())
                .build();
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
