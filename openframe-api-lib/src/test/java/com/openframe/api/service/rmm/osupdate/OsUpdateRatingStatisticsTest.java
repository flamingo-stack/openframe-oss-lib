package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.config.OsUpdateStabilityProperties;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;

class OsUpdateRatingStatisticsTest {

    private final OsUpdateRatingStatistics osUpdateRatingStatistics =
            new OsUpdateRatingStatistics(new OsUpdateStabilityProperties());

    @Test
    void findSortedScores_scoresAndNotRated_ratedOnesLowestFirst() {
        // execution
        List<Double> sorted = osUpdateRatingStatistics.findSortedScores(Arrays.asList(9.0, null, 4.0));

        // verifications
        assertThat(sorted).containsExactly(4.0, 9.0);
    }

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
    void countExpectedBlueScreenDevices_oneBlueScreenExpected_chanceOfAtLeastOne() {
        // execution
        double expected = osUpdateRatingStatistics.countExpectedBlueScreenDevices(Arrays.asList(1.0, 0.0, null));

        // verifications
        assertThat(expected).isCloseTo(1 - Math.exp(-1), offset(1e-9));
    }

    @Test
    void isProblem_twoOfFourDevicesWorse_problem() {
        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(List.of(4.0, 6.5, 9.0, 10.0), 0, 0.0);

        // verifications
        assertThat(problem).isTrue();
    }

    @Test
    void isProblem_oneWorseDevice_noProblem() {
        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(List.of(4.0, 10.0), 0, 0.0);

        // verifications
        assertThat(problem).isFalse();
    }

    @Test
    void isProblem_twoBlueScreensWhereNoneIsExpected_problem() {
        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(List.of(8.0, 8.0, 10.0), 2, 0.0);

        // verifications
        assertThat(problem).isTrue();
    }

    @Test
    void isProblem_twoBlueScreensWhereAboutTwoAreExpected_noProblem() {
        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(List.of(8.0, 8.0, 10.0), 2, 1.9);

        // verifications
        assertThat(problem).isFalse();
    }
}
