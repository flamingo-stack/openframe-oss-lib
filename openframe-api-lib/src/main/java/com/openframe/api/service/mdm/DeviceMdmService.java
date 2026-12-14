package com.openframe.api.service.mdm;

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

    private static final List<MdmDeviceAction> MENU = List.of(MdmDeviceAction.LOCK, MdmDeviceAction.UNLOCK,
            MdmDeviceAction.WIPE, MdmDeviceAction.VIEW_RECOVERY_KEY);

    private final DeviceMdmResponseMapper deviceMdmResponseMapper;

    public boolean isMdmPlatform(Machine machine) {
        return machine.getOsType() == OsType.WINDOWS;
    }

    public DeviceMdmResponse mdmOf(Machine machine) {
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
        String storedState = enrollment.getState().name();
        return MdmEnrollmentState.valueOf(storedState);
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
        return MENU.stream()
                .map(action -> availabilityOf(action, machine, state))
                .toList();
    }

    private MdmDeviceActionAvailability availabilityOf(MdmDeviceAction action, Machine machine,
                                                       MdmEnrollmentState state) {
        return switch (action) {
            case LOCK -> availability(action, lockUnavailableReason(machine, state));
            case UNLOCK -> unlockAvailability(machine, state);
            case WIPE -> availability(action, commandUnavailableReason(machine, state));
            case VIEW_RECOVERY_KEY -> availability(action, recoveryKeyUnavailableReason(machine, state));
        };
    }

    private static MdmDeviceActionAvailability availability(MdmDeviceAction action,
                                                            MdmActionUnavailableReason reason) {
        return new MdmDeviceActionAvailability(action, reason == null, reason);
    }

    private MdmDeviceActionAvailability unlockAvailability(Machine machine, MdmEnrollmentState state) {
        if (state == MdmEnrollmentState.WIPED) {
            return new MdmDeviceActionAvailability(MdmDeviceAction.UNLOCK, false, MdmActionUnavailableReason.WIPED);
        }
        return new MdmDeviceActionAvailability(MdmDeviceAction.UNLOCK, machine.isLocked(), null);
    }

    private MdmActionUnavailableReason lockUnavailableReason(Machine machine, MdmEnrollmentState state) {
        MdmActionUnavailableReason commandReason = commandUnavailableReason(machine, state);
        if (commandReason != null) {
            return commandReason;
        }
        return machine.hasRecoveryKeyStored() ? null : MdmActionUnavailableReason.NOT_ENCRYPTED;
    }

    private MdmActionUnavailableReason recoveryKeyUnavailableReason(Machine machine, MdmEnrollmentState state) {
        if (state == MdmEnrollmentState.WIPED) {
            return MdmActionUnavailableReason.WIPED;
        }
        return machine.hasRecoveryKeyStored() ? null : MdmActionUnavailableReason.NOT_ENCRYPTED;
    }

    private MdmActionUnavailableReason commandUnavailableReason(Machine machine, MdmEnrollmentState state) {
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
