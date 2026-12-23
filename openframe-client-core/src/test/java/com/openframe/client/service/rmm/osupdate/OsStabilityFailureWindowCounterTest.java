package com.openframe.client.service.rmm.osupdate;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsStabilityFailureWindowCounterTest {

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-11-08T00:00:00Z");

    private final OsStabilityFailureWindowCounter counter = new OsStabilityFailureWindowCounter();

    @Test
    void count_failuresAroundTheWindow_fromIncludedToExcluded() {
        // setup
        List<Instant> failures = List.of(FROM.minusSeconds(1), FROM, FROM.plusSeconds(3600), TO.minusSeconds(1), TO);

        // execution
        Integer count = counter.count(failures, FROM, TO);

        // verifications
        assertThat(count).isEqualTo(3);
    }

    @Test
    void count_unreadLog_unknown() {
        // execution
        Integer count = counter.count(null, FROM, TO);

        // verifications
        assertThat(count).isNull();
    }

    @Test
    void countFirstDay_failuresOnTheFirstAndSecondDay_onlyTheFirstDayCounted() {
        // setup
        List<Instant> failures = List.of(FROM.plusSeconds(60), FROM.plusSeconds(86_399), FROM.plusSeconds(86_400));

        // execution
        Integer firstDay = counter.countFirstDay(failures, FROM, TO);

        // verifications
        assertThat(firstDay).isEqualTo(2);
    }

    @Test
    void countFirstDay_windowShorterThanADay_endsWithTheWindow() {
        // setup
        Instant windowEnd = FROM.plusSeconds(3600);
        List<Instant> failures = List.of(FROM.plusSeconds(60), windowEnd.plusSeconds(60));

        // execution
        Integer firstDay = counter.countFirstDay(failures, FROM, windowEnd);

        // verifications
        assertThat(firstDay).isEqualTo(1);
    }

    @Test
    void coveredDays_logWholeFromInsideTheWindow_daysFromThen() {
        // setup
        Instant since = Instant.parse("2026-11-05T12:00:00Z");

        // execution
        double coveredDays = counter.coveredDays(since, FROM, TO);

        // verifications
        assertThat(coveredDays).isEqualTo(2.5);
    }

    @Test
    void coveredDays_logWholeFromBeforeTheWindow_theWholeWindow() {
        // execution
        double coveredDays = counter.coveredDays(FROM.minusSeconds(86_400), FROM, TO);

        // verifications
        assertThat(coveredDays).isEqualTo(7);
    }

    @Test
    void coveredDays_unreadLog_none() {
        // execution
        double coveredDays = counter.coveredDays(null, FROM, TO);

        // verifications
        assertThat(coveredDays).isZero();
    }

    @Test
    void days_toBeforeFrom_none() {
        // execution
        double days = counter.days(TO, FROM);

        // verifications
        assertThat(days).isZero();
    }

    @Test
    void perDay_countOverDays_rate() {
        // execution
        Double perDay = counter.perDay(7, 14);

        // verifications
        assertThat(perDay).isEqualTo(0.5);
    }

    @Test
    void perDay_unknownCountOrNoDay_unknown() {
        // execution
        Double unknownCount = counter.perDay(null, 14);
        Double noDay = counter.perDay(3, 0);

        // verifications
        assertThat(unknownCount).isNull();
        assertThat(noDay).isNull();
    }
}
