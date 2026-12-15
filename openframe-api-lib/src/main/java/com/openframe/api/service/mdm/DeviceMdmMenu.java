package com.openframe.api.service.mdm;

import com.openframe.api.dto.device.mdm.MdmActionUnavailableReason;
import com.openframe.api.dto.device.mdm.MdmDeviceAction;
import com.openframe.api.dto.device.mdm.MdmDeviceActionAvailability;
import com.openframe.data.document.device.Machine;

import java.util.List;

record DeviceMdmMenu(Machine machine) {

    List<MdmDeviceActionAvailability> actions() {
        if (machine.isWiped()) {
            return List.of(wiped(MdmDeviceAction.LOCK), wiped(MdmDeviceAction.UNLOCK), wiped(MdmDeviceAction.WIPE),
                    wiped(MdmDeviceAction.VIEW_RECOVERY_KEY));
        }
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
        return new MdmDeviceActionAvailability(MdmDeviceAction.UNLOCK, machine.isLocked(), null);
    }

    private MdmDeviceActionAvailability wipe() {
        return command(MdmDeviceAction.WIPE);
    }

    private MdmDeviceActionAvailability viewRecoveryKey() {
        return needsRecoveryKey(MdmDeviceAction.VIEW_RECOVERY_KEY);
    }

    private MdmDeviceActionAvailability command(MdmDeviceAction action) {
        if (!machine.isMdmManaged()) {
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

    private MdmDeviceActionAvailability wiped(MdmDeviceAction action) {
        return unavailable(action, MdmActionUnavailableReason.WIPED);
    }

    private MdmDeviceActionAvailability available(MdmDeviceAction action) {
        return new MdmDeviceActionAvailability(action, true, null);
    }

    private MdmDeviceActionAvailability unavailable(MdmDeviceAction action, MdmActionUnavailableReason reason) {
        return new MdmDeviceActionAvailability(action, false, reason);
    }
}
