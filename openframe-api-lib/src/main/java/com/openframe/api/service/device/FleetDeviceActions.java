package com.openframe.api.service.device;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import lombok.experimental.UtilityClass;

@UtilityClass
final class FleetDeviceActions {

    private static final int CLIENT_ERROR_FROM = 400;
    private static final int SERVER_ERROR_FROM = 500;

    static boolean isManagedWindows(Machine machine) {
        return DeviceStatus.CONNECTED.contains(machine.getStatus()) && machine.getOsType() == OsType.WINDOWS;
    }

    static boolean isRefusal(FleetMdmApiException failure) {
        int status = failure.getStatusCode();
        return status >= CLIENT_ERROR_FROM && status < SERVER_ERROR_FROM;
    }
}
