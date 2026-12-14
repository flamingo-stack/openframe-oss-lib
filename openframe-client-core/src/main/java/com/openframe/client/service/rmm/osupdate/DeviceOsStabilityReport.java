package com.openframe.client.service.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.List;

// What went wrong on the device over the last 90 days, oldest first. A null list = the device could not read it.
@Value
@Builder
public class DeviceOsStabilityReport {

    Double windowsIndex;

    // From when blueScreens and unexpectedShutdowns are whole. Null = the System log could not be read.
    Instant since;

    List<Instant> blueScreens;

    List<Instant> unexpectedShutdowns;

    // From when appCrashes is whole. Null = the Application log could not be read.
    Instant appCrashesSince;

    List<DeviceOsAppCrash> appCrashes;

    // The last start of Windows. Null = the device cannot tell.
    Instant lastBootAt;
}
