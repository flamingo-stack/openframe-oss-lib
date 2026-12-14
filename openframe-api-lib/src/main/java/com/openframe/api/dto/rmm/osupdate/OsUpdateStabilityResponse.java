package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReasonType;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

// How stable one device was after one install of one OS update.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateStabilityResponse {

    private Instant installedAt;
    private List<String> installedTogether;
    // Null = no restart yet, or the device cannot tell.
    private Instant bootedAt;
    private OsUpdateStabilityStatus status;
    // Null = COLLECTING or NOT_RATED.
    private Double score;
    private List<Reason> reasons;
    private int onlineHours;
    private Instant closesAt;
    private Double windowsIndexBefore;
    private Double windowsIndexAfter;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Reason {

        private OsUpdateStabilityReasonType type;
        private Integer afterInstall;
        private Double expected;
        private Integer firstDay;
        private double penalty;
        private List<String> programs;
    }
}
