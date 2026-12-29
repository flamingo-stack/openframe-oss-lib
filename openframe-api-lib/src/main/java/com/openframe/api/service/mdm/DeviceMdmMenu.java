package com.openframe.api.service.mdm;

import com.openframe.api.dto.device.mdm.MdmActionUnavailableReason;
import com.openframe.api.dto.device.mdm.MdmDeviceAction;
import com.openframe.api.dto.device.mdm.MdmDeviceActionAvailability;
import com.openframe.data.document.device.Machine;

import java.util.List;

record DeviceMdmMenu(Machine machine) {

    private static final List<MdmDeviceAction> WINDOWS_ACTIONS = List.of(MdmDeviceAction.LOCK, MdmDeviceAction.UNLOCK,
            MdmDeviceAction.WIPE, MdmDeviceAction.VIEW_RECOVERY_KEY);
    private static final List<MdmDeviceAction> MAC_ACTIONS = List.of(MdmDeviceAction.LOCK, MdmDeviceAction.UNLOCK,
            MdmDeviceAction.WIPE);

    List<MdmDeviceActionAvailability> actions() {
        List<MdmDeviceAction> offered = machine.isMac() ? MAC_ACTIONS : WINDOWS_ACTIONS;
        return offered.stream().map(this::availabilityOf).toList();
    }

    private MdmDeviceActionAvailability availabilityOf(MdmDeviceAction action) {
        if (machine.isWiped()) {
            return new MdmDeviceActionAvailability(action, MdmActionUnavailableReason.WIPED);
        }
        return switch (action) {
            case LOCK -> machine.isMac() ? command(MdmDeviceAction.LOCK) : bitLockerLock();
            case UNLOCK -> unlock();
            case WIPE -> command(MdmDeviceAction.WIPE);
            case VIEW_RECOVERY_KEY -> needsRecoveryKey(MdmDeviceAction.VIEW_RECOVERY_KEY);
        };
    }

    private MdmDeviceActionAvailability bitLockerLock() {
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
        boolean maybeLockedBeforeItsAnswer = machine.isMac() && machine.isLockPending();
        boolean available = machine.isLocked() || maybeLockedBeforeItsAnswer;
        return new MdmDeviceActionAvailability(MdmDeviceAction.UNLOCK, available, null);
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
