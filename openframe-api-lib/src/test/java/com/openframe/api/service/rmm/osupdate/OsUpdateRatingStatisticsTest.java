package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
import com.openframe.data.document.rmm.osupdate.OsStabilityFailures;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;

class OsUpdateRatingStatisticsTest {

    private static final Instant NOW = Instant.parse("2026-12-10T00:00:00Z");

    private final OsUpdateRatingStatistics osUpdateRatingStatistics =
            new OsUpdateRatingStatistics(new OsUpdateStabilityProperties());

    @Test
    void findMedian_oddCount_theMiddleScore() {
        // execution
        Double median = osUpdateRatingStatistics.findMedian(List.of(4.0, 6.5, 9.0));

        // verifications
        assertThat(median).isEqualTo(6.5);
    }

    @Test
    void findMedian_evenCount_betweenTheMiddleTwoRoundedToATenth() {
        // execution
        Double median = osUpdateRatingStatistics.findMedian(List.of(4.0, 6.5, 9.0, 10.0));

        // verifications
        assertThat(median).isEqualTo(7.8);
    }

    @Test
    void findMedian_noScores_none() {
        // execution
        Double median = osUpdateRatingStatistics.findMedian(List.of());

        // verifications
        assertThat(median).isNull();
    }

    @Test
    void countCollecting_windowOpenAndWindowClosed_onlyTheOpenOne() {
        // setup
        List<OsUpdateStability> devices = List.of(
                collecting(NOW.plus(Duration.ofDays(1))),
                collecting(NOW.minus(Duration.ofDays(1))),
                rated(9.0, 0, 0.0));

        // execution
        int collecting = osUpdateRatingStatistics.countCollecting(devices, NOW);

        // verifications
        assertThat(collecting).isEqualTo(1);
    }

    @Test
    void isProblem_twoOfFourDevicesWorse_problem() {
        // setup
        List<OsUpdateStability> devices = List.of(
                rated(10.0, 0, 0.0), rated(9.0, 0, 0.0), rated(6.5, 0, 0.0), rated(4.0, 0, 0.0));

        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(devices);

        // verifications
        assertThat(problem).isTrue();
    }

    @Test
    void isProblem_oneWorseDevice_noProblem() {
        // setup
        List<OsUpdateStability> devices = List.of(rated(10.0, 0, 0.0), rated(4.0, 0, 0.0));

        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(devices);

        // verifications
        assertThat(problem).isFalse();
    }

    @Test
    void isProblem_twoBlueScreensOnDevicesThatNeverHaveThem_problem() {
        // setup
        List<OsUpdateStability> devices = List.of(
                rated(8.0, 1, 0.0), rated(8.0, 1, 0.0), rated(10.0, 0, 0.0));

        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(devices);

        // verifications
        assertThat(problem).isTrue();
    }

    @Test
    void isProblem_twoBlueScreensOnDevicesThatHaveThemDaily_noProblem() {
        // setup
        List<OsUpdateStability> devices = List.of(
                rated(8.0, 1, 1.0), rated(8.0, 1, 1.0), rated(10.0, 0, 1.0));

        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(devices);

        // verifications
        assertThat(problem).isFalse();
    }

    @Test
    void countExpectedBlueScreenDevices_oneBlueScreenADayForADay_chanceOfAtLeastOne() {
        // setup
        List<OsUpdateStability> devices = List.of(rated(10.0, 0, 1.0));

        // execution
        double expected = osUpdateRatingStatistics.countExpectedBlueScreenDevices(devices);

        // verifications
        assertThat(expected).isCloseTo(1 - Math.exp(-1), offset(1e-9));
    }

    private static OsUpdateStability rated(double score, int blueScreens, double blueScreensPerDay) {
        return OsUpdateStability.builder()
                .status(OsUpdateStabilityStatus.PRELIMINARY)
                .score(score)
                .baseline(OsStabilityBaseline.builder().blueScreensPerDay(blueScreensPerDay).build())
                .afterInstall(OsStabilityFailures.builder().days(1).blueScreens(blueScreens).build())
                .build();
    }

    private static OsUpdateStability collecting(Instant closesAt) {
        return OsUpdateStability.builder()
                .status(OsUpdateStabilityStatus.COLLECTING)
                .closesAt(closesAt)
                .build();
    }
}
