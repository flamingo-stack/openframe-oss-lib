package com.openframe.api.service.device;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;

final class FleetDeviceActions {

    private FleetDeviceActions() {
    }

    static boolean isManagedWindows(Machine machine) {
        return DeviceStatus.CONNECTED.contains(machine.getStatus()) && machine.getOsType() == OsType.WINDOWS;
    }

    static boolean isRefusal(FleetMdmApiException failure) {
        int status = failure.getStatusCode();
        return status >= 400 && status < 500;
    }
}
