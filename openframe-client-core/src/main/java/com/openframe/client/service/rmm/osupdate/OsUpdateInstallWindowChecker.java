package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

// The install window of a policy by the clock of a device: the agent gets only the moment it ends, as an Instant.
@Slf4j
@Component
public class OsUpdateInstallWindowChecker {

    // The end of the window that is open on the device at now. Null = the window is closed there, or the device's
    // time zone (Machine.timezone) is null or unknown and its hours cannot be told.
    // installWindow: not null. A window whose toTime is earlier than its fromTime ends on the next day and belongs
    // to the day it starts on.
    public Instant findOpenWindowEnd(OsUpdateInstallWindow installWindow, String timezone, Instant now) {
        ZoneId zoneId = toZoneId(timezone);
        if (zoneId == null) {
            return null;
        }
        ZonedDateTime localNow = now.atZone(zoneId);
        LocalDate today = localNow.toLocalDate();
        LocalTime time = localNow.toLocalTime();
        List<DayOfWeek> daysOfWeek = installWindow.getDaysOfWeek();
        LocalTime fromTime = LocalTime.parse(installWindow.getFromTime());
        LocalTime toTime = LocalTime.parse(installWindow.getToTime());
        boolean afterFrom = !time.isBefore(fromTime);
        boolean beforeTo = time.isBefore(toTime);
        LocalDate endDay;
        if (fromTime.isBefore(toTime)) {
            boolean open = daysOfWeek.contains(today.getDayOfWeek()) && afterFrom && beforeTo;
            endDay = open ? today : null;
        } else if (afterFrom && daysOfWeek.contains(today.getDayOfWeek())) {
            endDay = today.plusDays(1);
        } else {
            LocalDate yesterday = today.minusDays(1);
            boolean open = beforeTo && daysOfWeek.contains(yesterday.getDayOfWeek());
            endDay = open ? today : null;
        }
        if (endDay == null) {
            return null;
        }
        ZonedDateTime end = endDay.atTime(toTime).atZone(zoneId);
        return end.toInstant();
    }

    // Null = no zone or one Java does not know.
    private static ZoneId toZoneId(String timezone) {
        if (timezone == null) {
            return null;
        }
        try {
            return ZoneId.of(timezone);
        } catch (DateTimeException unknownZone) {
            log.debug("Unknown time zone {}: the install window cannot be told", timezone);
            return null;
        }
    }
}
