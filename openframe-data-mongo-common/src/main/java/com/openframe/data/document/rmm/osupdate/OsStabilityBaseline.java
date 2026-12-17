package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

// How often the device failed before the install, set once. A null rate = its log could not be read.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsStabilityBaseline {

    private Instant from;
    private Instant to;
    // Days of the window the System log covers (blue screens, unexpected shutdowns).
    private double systemDays;
    // Days of the window the Application log covers (app crashes).
    private double applicationDays;
    private Double blueScreensPerDay;
    private Double unexpectedShutdownsPerDay;
    private Double appCrashesPerDay;
    // true = a log covered too few days: its rates are the average of the devices of the same OS version.
    private boolean fromPeers;
}
