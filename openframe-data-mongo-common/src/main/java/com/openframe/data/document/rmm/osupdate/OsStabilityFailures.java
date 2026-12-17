package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

// The failures from the restart that applied the update (else the install) to `to`. A null count = its log could
// not be read.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsStabilityFailures {

    private Instant to;
    private double days;
    private Integer blueScreens;
    private Integer unexpectedShutdowns;
    private Integer appCrashes;
    private Integer firstDayBlueScreens;
    private Integer firstDayUnexpectedShutdowns;
}
