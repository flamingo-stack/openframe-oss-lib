package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.DayOfWeek;
import java.util.List;

/**
 * The days and hours a policy allows installs and restarts in, by the clock of the device, not of the server.
 * toTime earlier than fromTime = the window ends on the next day.
 * WARNING: the policy only stores it: nothing holds an install back outside the window yet.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateInstallWindow {

    private List<DayOfWeek> daysOfWeek;

    // HH:mm, 24 hours.
    private String fromTime;

    private String toTime;
}
