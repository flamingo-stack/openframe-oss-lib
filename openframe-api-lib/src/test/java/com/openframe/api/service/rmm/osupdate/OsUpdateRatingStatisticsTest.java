package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilitySummary.DeviceCounts;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateRatingStatisticsTest {

    private final OsUpdateRatingStatistics osUpdateRatingStatistics =
            new OsUpdateRatingStatistics(new OsUpdateStabilityProperties());

    @Test
    void isProblem_twoOfFourDevicesWorse_problem() {
        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(counts(4, 2, 0, 0.0));

        // verifications
        assertThat(problem).isTrue();
    }

    @Test
    void isProblem_oneWorseDevice_noProblem() {
        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(counts(2, 1, 0, 0.0));

        // verifications
        assertThat(problem).isFalse();
    }

    @Test
    void isProblem_twoWorseOfThirty_belowTheShareNoProblem() {
        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(counts(30, 2, 0, 0.0));

        // verifications
        assertThat(problem).isFalse();
    }

    @Test
    void isProblem_twoBlueScreensWhereNoneIsExpected_problem() {
        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(counts(3, 0, 2, 0.0));

        // verifications
        assertThat(problem).isTrue();
    }

    @Test
    void isProblem_twoBlueScreensWhereAboutTwoAreExpected_noProblem() {
        // execution
        boolean problem = osUpdateRatingStatistics.isProblem(counts(3, 0, 2, 1.9));

        // verifications
        assertThat(problem).isFalse();
    }

    @Test
    void hasEnoughRated_oneRatedDevice_notEnough() {
        // execution
        boolean enough = osUpdateRatingStatistics.hasEnoughRated(counts(1, 0, 0, 0.0));

        // verifications
        assertThat(enough).isFalse();
    }

    @Test
    void countWithout_partOfTheDevices_everyCountMinusThePart() {
        // setup
        DeviceCounts all = DeviceCounts.builder().deviceCount(5).ratedDeviceCount(4).worseDeviceCount(3)
                .blueScreenDeviceCount(2).expectedBlueScreenDeviceCount(1.5).build();
        DeviceCounts part = DeviceCounts.builder().deviceCount(2).ratedDeviceCount(2).worseDeviceCount(1)
                .blueScreenDeviceCount(1).expectedBlueScreenDeviceCount(0.5).build();

        // execution
        DeviceCounts without = osUpdateRatingStatistics.countWithout(all, part);

        // verifications
        assertThat(without).isEqualTo(DeviceCounts.builder().deviceCount(3).ratedDeviceCount(2).worseDeviceCount(2)
                .blueScreenDeviceCount(1).expectedBlueScreenDeviceCount(1.0).build());
    }

    @Test
    void countWithout_noPart_allTheDevices() {
        // setup
        DeviceCounts all = counts(4, 2, 1, 0.5);

        // execution
        DeviceCounts without = osUpdateRatingStatistics.countWithout(all, null);

        // verifications
        assertThat(without).isEqualTo(all);
    }

    private static DeviceCounts counts(int rated, int worse, int blueScreens, double expected) {
        return DeviceCounts.builder()
                .deviceCount(rated)
                .ratedDeviceCount(rated)
                .worseDeviceCount(worse)
                .blueScreenDeviceCount(blueScreens)
                .expectedBlueScreenDeviceCount(expected)
                .build();
    }
}
