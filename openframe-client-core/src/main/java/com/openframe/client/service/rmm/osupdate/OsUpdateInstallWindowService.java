package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;

// The install window of a policy by the clock of a device: the agent gets only the moment it ends, as an Instant.
@Slf4j
@Service
public class OsUpdateInstallWindowService {

    // The end of the window that is open on the device at now. Empty = the window is closed there, or the device's
    // time zone (Machine.timezone) is missing or unknown and its hours cannot be told.
    public Optional<Instant> findOpenWindowEnd(OsUpdateInstallWindow installWindow, String timezone, Instant now) {
        return toZoneId(timezone)
                .flatMap(zoneId -> findOpenWindowEnd(installWindow, now.atZone(zoneId)));
    }

    // A window whose toTime is not after its fromTime ends on the next day and belongs to the day it starts on.
    private static Optional<Instant> findOpenWindowEnd(OsUpdateInstallWindow installWindow, ZonedDateTime localNow) {
        LocalTime fromTime = LocalTime.parse(installWindow.getFromTime());
        LocalTime toTime = LocalTime.parse(installWindow.getToTime());
        boolean endsNextDay = !fromTime.isBefore(toTime);
        LocalDateTime localDateTime = localNow.toLocalDateTime();
        LocalDate today = localDateTime.toLocalDate();
        boolean inTailOfYesterdaysWindow = endsNextDay && localDateTime.toLocalTime().isBefore(toTime);
        LocalDate startDay = inTailOfYesterdaysWindow ? today.minusDays(1) : today;
        if (!installWindow.getDaysOfWeek().contains(startDay.getDayOfWeek())) {
            return Optional.empty();
        }
        LocalDateTime start = startDay.atTime(fromTime);
        LocalDate endDay = endsNextDay ? startDay.plusDays(1) : startDay;
        LocalDateTime end = endDay.atTime(toTime);
        boolean open = !localDateTime.isBefore(start) && localDateTime.isBefore(end);
        if (!open) {
            return Optional.empty();
        }
        ZonedDateTime endOnTheDevice = end.atZone(localNow.getZone());
        return Optional.of(endOnTheDevice.toInstant());
    }

    private static Optional<ZoneId> toZoneId(String timezone) {
        if (timezone == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(ZoneId.of(timezone));
        } catch (DateTimeException unknownZone) {
            log.debug("Unknown time zone {}: the install window cannot be told", timezone);
            return Optional.empty();
        }
    }
}
