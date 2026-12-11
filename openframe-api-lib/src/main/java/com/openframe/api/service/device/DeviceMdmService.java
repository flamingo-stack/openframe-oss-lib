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
import com.openframe.api.mapper.DeviceMdmResponseMapper;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DeviceMdmService {

    // TODO(CU-17tkuw6a8d9): UNLOCK and VIEW_RECOVERY_KEY, and NOT_ENCRYPTED for LOCK, once the recovery key is served
    private static final List<MdmDeviceAction> MENU = List.of(MdmDeviceAction.LOCK, MdmDeviceAction.WIPE);

    private final DeviceMdmResponseMapper deviceMdmResponseMapper;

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
        MdmEnrollmentState state = stateOf(machine);
        MdmStatus status = statusOf(machine, state);
        List<MdmDeviceActionAvailability> actions = actionsOf(machine, state);
        LockResponse lock = deviceMdmResponseMapper.toLockResponse(machine.getLock());
        WipeResponse wipe = deviceMdmResponseMapper.toWipeResponse(machine.getWipe());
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

    private MdmEnrollmentState stateOf(Machine machine) {
        if (machine.isWiped()) {
            return MdmEnrollmentState.WIPED;
        }
        DeviceMdmEnrollment enrollment = machine.getMdmEnrollment();
        if (enrollment == null || enrollment.getState() == null) {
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

    private MdmStatus statusOf(Machine machine, MdmEnrollmentState state) {
        if (state == MdmEnrollmentState.WIPED) {
            return MdmStatus.WIPED;
        }
        if (machine.isWipePending()) {
            return MdmStatus.WIPE_PENDING;
        }
        if (machine.isLockPending()) {
            return MdmStatus.LOCK_PENDING;
        }
        if (machine.isLocked()) {
            return MdmStatus.LOCKED;
        }
        return state.getStatus();
    }

    private List<MdmDeviceActionAvailability> actionsOf(Machine machine, MdmEnrollmentState state) {
        MdmActionUnavailableReason reason = unavailableReasonOf(machine, state);
        boolean available = reason == null;
        return MENU.stream()
                .map(action -> new MdmDeviceActionAvailability(action, available, reason))
                .toList();
    }

    private MdmActionUnavailableReason unavailableReasonOf(Machine machine, MdmEnrollmentState state) {
        if (state == MdmEnrollmentState.WIPED) {
            return MdmActionUnavailableReason.WIPED;
        }
        if (state != MdmEnrollmentState.MANAGED) {
            return MdmActionUnavailableReason.NOT_IN_MDM;
        }
        if (machine.hasPendingMdmAction()) {
            return MdmActionUnavailableReason.ACTION_PENDING;
        }
        if (machine.isLocked()) {
            return MdmActionUnavailableReason.LOCKED;
        }
        return null;
    }
}
