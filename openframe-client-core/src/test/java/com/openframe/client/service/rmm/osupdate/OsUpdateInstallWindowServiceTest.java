package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateInstallWindowServiceTest {

    // 2026-12-07 is a Monday. Kyiv is UTC+2 in December.
    private static final String KYIV = "Europe/Kyiv";
    private static final List<DayOfWeek> MONDAY = List.of(DayOfWeek.MONDAY);

    private final OsUpdateInstallWindowService service = new OsUpdateInstallWindowService();

    @Test
    void findOpenWindowEnd_insideASameDayWindowByTheDevicesClock_itsEndThatDayInUtc() {
        // setup
        OsUpdateInstallWindow window = window(MONDAY, "09:00", "17:00");
        Instant mondayNoonInKyiv = Instant.parse("2026-12-07T10:00:00Z");

        // execution
        Optional<Instant> end = service.findOpenWindowEnd(window, KYIV, mondayNoonInKyiv);

        // verifications
        assertThat(end).contains(Instant.parse("2026-12-07T15:00:00Z"));
    }

    @Test
    void findOpenWindowEnd_openByUtcButNotByTheDevicesClock_empty() {
        // setup
        OsUpdateInstallWindow window = window(MONDAY, "09:00", "17:00");
        Instant monday1630Utc = Instant.parse("2026-12-07T16:30:00Z");

        // execution
        Optional<Instant> end = service.findOpenWindowEnd(window, KYIV, monday1630Utc);

        // verifications
        assertThat(end).isEmpty();
    }

    @Test
    void findOpenWindowEnd_dayNotInTheWindow_empty() {
        // setup
        OsUpdateInstallWindow window = window(List.of(DayOfWeek.TUESDAY), "09:00", "17:00");
        Instant mondayNoonInKyiv = Instant.parse("2026-12-07T10:00:00Z");

        // execution
        Optional<Instant> end = service.findOpenWindowEnd(window, KYIV, mondayNoonInKyiv);

        // verifications
        assertThat(end).isEmpty();
    }

    @Test
    void findOpenWindowEnd_windowOverMidnightStartedToday_endsTheNextDay() {
        // setup
        OsUpdateInstallWindow window = window(MONDAY, "22:00", "04:00");
        Instant monday2300InKyiv = Instant.parse("2026-12-07T21:00:00Z");

        // execution
        Optional<Instant> end = service.findOpenWindowEnd(window, KYIV, monday2300InKyiv);

        // verifications
        assertThat(end).contains(Instant.parse("2026-12-08T02:00:00Z"));
    }

    @Test
    void findOpenWindowEnd_afterMidnightOfAWindowThatStartedYesterday_endsToday() {
        // setup
        OsUpdateInstallWindow window = window(MONDAY, "22:00", "04:00");
        Instant tuesday0200InKyiv = Instant.parse("2026-12-08T00:00:00Z");

        // execution
        Optional<Instant> end = service.findOpenWindowEnd(window, KYIV, tuesday0200InKyiv);

        // verifications
        assertThat(end).contains(Instant.parse("2026-12-08T02:00:00Z"));
    }

    @Test
    void findOpenWindowEnd_afterMidnightButTheWindowDidNotStartYesterday_empty() {
        // setup
        OsUpdateInstallWindow window = window(List.of(DayOfWeek.TUESDAY), "22:00", "04:00");
        Instant tuesday0200InKyiv = Instant.parse("2026-12-08T00:00:00Z");

        // execution
        Optional<Instant> end = service.findOpenWindowEnd(window, KYIV, tuesday0200InKyiv);

        // verifications
        assertThat(end).isEmpty();
    }

    @Test
    void findOpenWindowEnd_beforeTheStartOfAnOvernightWindowOfToday_empty() {
        // setup
        OsUpdateInstallWindow window = window(MONDAY, "22:00", "04:00");
        Instant monday2100InKyiv = Instant.parse("2026-12-07T19:00:00Z");

        // execution
        Optional<Instant> end = service.findOpenWindowEnd(window, KYIV, monday2100InKyiv);

        // verifications
        assertThat(end).isEmpty();
    }

    @Test
    void findOpenWindowEnd_timeZoneUnknownOrMissing_empty() {
        // setup
        OsUpdateInstallWindow window = window(MONDAY, "00:00", "23:59");
        Instant mondayNoon = Instant.parse("2026-12-07T12:00:00Z");

        // execution + verifications
        assertThat(service.findOpenWindowEnd(window, "Mars/Olympus", mondayNoon)).isEmpty();
        assertThat(service.findOpenWindowEnd(window, null, mondayNoon)).isEmpty();
    }

    private static OsUpdateInstallWindow window(List<DayOfWeek> daysOfWeek, String fromTime, String toTime) {
        return OsUpdateInstallWindow.builder()
                .daysOfWeek(daysOfWeek)
                .fromTime(fromTime)
                .toTime(toTime)
                .build();
    }
}
