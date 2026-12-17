package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

// What lowered the score: how many failures came after the install against how many the device usually has.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateStabilityReason {

    private OsUpdateStabilityReasonType type;
    // Null with ROLLED_BACK.
    private Integer afterInstall;
    private Double expected;
    // Within a day of the install. Null with APP_CRASHES and ROLLED_BACK.
    private Integer firstDay;
    private double penalty;
    // With APP_CRASHES: the programs that crashed most after the install, up to 3. Empty with the other types.
    private List<String> programs;
}
