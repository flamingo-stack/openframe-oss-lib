package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import lombok.Value;

import java.time.Instant;

/** Reports a Windows profile delivery change for incident processing. */
@Value
public class WindowsProfileStatusChanged {

    private final WindowsProfileDeviceStatus current;
    private final Instant occurredAt;
}
