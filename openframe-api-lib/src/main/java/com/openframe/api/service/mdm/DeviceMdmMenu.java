package com.openframe.api.service.mdm;

import com.openframe.api.dto.device.mdm.MdmActionUnavailableReason;
import com.openframe.api.dto.device.mdm.MdmDeviceAction;
import com.openframe.api.dto.device.mdm.MdmDeviceActionAvailability;
import com.openframe.api.dto.device.mdm.MdmEnrollmentState;
import com.openframe.data.document.device.Machine;
import lombok.RequiredArgsConstructor;

import java.util.List;

@RequiredArgsConstructor
class DeviceMdmMenu {

    private final Machine machine;
    private final MdmEnrollmentState state;

    List<MdmDeviceActionAvailability> actions() {
        return List.of(lock(), unlock(), wipe(), viewRecoveryKey());
    }

    private MdmDeviceActionAvailability lock() {
        MdmDeviceActionAvailability command = command(MdmDeviceAction.LOCK);
        if (!command.isAvailable()) {
            return command;
        }
        return needsRecoveryKey(MdmDeviceAction.LOCK);
    }

    private MdmDeviceActionAvailability unlock() {
        if (isWiped()) {
            return unavailable(MdmDeviceAction.UNLOCK, MdmActionUnavailableReason.WIPED);
        }
        return new MdmDeviceActionAvailability(MdmDeviceAction.UNLOCK, machine.isLocked(), null);
    }

    private MdmDeviceActionAvailability wipe() {
        return command(MdmDeviceAction.WIPE);
    }

    private MdmDeviceActionAvailability viewRecoveryKey() {
        if (isWiped()) {
            return unavailable(MdmDeviceAction.VIEW_RECOVERY_KEY, MdmActionUnavailableReason.WIPED);
        }
        return needsRecoveryKey(MdmDeviceAction.VIEW_RECOVERY_KEY);
    }

    private MdmDeviceActionAvailability command(MdmDeviceAction action) {
        if (isWiped()) {
            return unavailable(action, MdmActionUnavailableReason.WIPED);
        }
        if (state != MdmEnrollmentState.MANAGED) {
            return unavailable(action, MdmActionUnavailableReason.NOT_IN_MDM);
        }
        if (machine.hasPendingMdmAction()) {
            return unavailable(action, MdmActionUnavailableReason.ACTION_PENDING);
        }
        if (machine.isLocked()) {
            return unavailable(action, MdmActionUnavailableReason.LOCKED);
        }
        return available(action);
    }

    private MdmDeviceActionAvailability needsRecoveryKey(MdmDeviceAction action) {
        if (machine.hasRecoveryKeyStored()) {
            return available(action);
        }
        return unavailable(action, MdmActionUnavailableReason.NOT_ENCRYPTED);
    }

    private boolean isWiped() {
        return state == MdmEnrollmentState.WIPED;
    }

    private MdmDeviceActionAvailability available(MdmDeviceAction action) {
        return new MdmDeviceActionAvailability(action, true, null);
    }

    private MdmDeviceActionAvailability unavailable(MdmDeviceAction action, MdmActionUnavailableReason reason) {
        return new MdmDeviceActionAvailability(action, false, reason);
    }
}
