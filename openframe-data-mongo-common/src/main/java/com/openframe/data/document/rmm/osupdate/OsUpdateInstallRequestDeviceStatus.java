package com.openframe.data.document.rmm.osupdate;

public enum OsUpdateInstallRequestDeviceStatus {
    SENT,
    ACCEPTED,
    REJECTED,
    NOT_DELIVERED,
    // The device installed nothing by the command: its startBefore passed, or the device did not trust its clock.
    NOT_STARTED
}
