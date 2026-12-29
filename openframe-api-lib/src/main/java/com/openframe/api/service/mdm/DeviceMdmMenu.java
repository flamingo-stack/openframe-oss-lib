package com.openframe.api.service.mdm;

import com.openframe.api.dto.device.mdm.MdmActionUnavailableReason;
import com.openframe.api.dto.device.mdm.MdmDeviceAction;
import com.openframe.api.dto.device.mdm.MdmDeviceActionAvailability;
import com.openframe.data.document.device.Machine;

import java.util.List;

record DeviceMdmMenu(Machine machine) {

    List<MdmDeviceActionAvailability> actions() {
        if (machine.isWiped()) {
            return List.of(
                    new MdmDeviceActionAvailability(MdmDeviceAction.LOCK, MdmActionUnavailableReason.WIPED),
                    new MdmDeviceActionAvailability(MdmDeviceAction.UNLOCK, MdmActionUnavailableReason.WIPED),
                    new MdmDeviceActionAvailability(MdmDeviceAction.WIPE, MdmActionUnavailableReason.WIPED),
                    new MdmDeviceActionAvailability(MdmDeviceAction.VIEW_RECOVERY_KEY, MdmActionUnavailableReason.WIPED));
        }
        return List.of(lock(), unlock(), wipe(), viewRecoveryKey());
    }

    private MdmDeviceActionAvailability lock() {
        MdmDeviceActionAvailability command = command(MdmDeviceAction.LOCK);
        if (!command.isAvailable()) {
            return command;
        }
        if (machine.isBitLockerReportedOff()) {
            return new MdmDeviceActionAvailability(MdmDeviceAction.LOCK, MdmActionUnavailableReason.NOT_ENCRYPTED);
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
            return new MdmDeviceActionAvailability(action, MdmActionUnavailableReason.NOT_IN_MDM);
        }
        if (machine.hasPendingMdmAction()) {
            return new MdmDeviceActionAvailability(action, MdmActionUnavailableReason.ACTION_PENDING);
        }
        if (machine.isLocked()) {
            return new MdmDeviceActionAvailability(action, MdmActionUnavailableReason.LOCKED);
        }
        return new MdmDeviceActionAvailability(action);
    }

    private MdmDeviceActionAvailability needsRecoveryKey(MdmDeviceAction action) {
        if (machine.hasRecoveryKeyStored()) {
            return new MdmDeviceActionAvailability(action);
        }
        return new MdmDeviceActionAvailability(action, MdmActionUnavailableReason.NOT_ENCRYPTED);
    }
}
