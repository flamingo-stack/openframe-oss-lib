package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.config.OsUpdateStabilityProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

// The tenant figures of an update from the numbers of its devices, each device by its latest install of it.
@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateRatingStatistics {

    private final OsUpdateStabilityProperties osUpdateStabilityProperties;

    // The scores of the rated devices, lowest first.
    public List<Double> findSortedScores(List<Double> scores) {
        return scores.stream()
                .filter(Objects::nonNull)
                .sorted()
                .toList();
    }

    public Double findMedian(List<Double> sortedScores) {
        int count = sortedScores.size();
        if (count == 0) {
            return null;
        }
        int middle = count / 2;
        if (count % 2 == 1) {
            return sortedScores.get(middle);
        }
        double betweenTheMiddleTwo = (sortedScores.get(middle - 1) + sortedScores.get(middle)) / 2;
        return Math.round(betweenTheMiddleTwo * 10) / 10.0;
    }

    public int countWorse(List<Double> scores) {
        double worseThanScore = osUpdateStabilityProperties.getWorseThanScore();
        long worse = scores.stream()
                .filter(score -> score < worseThanScore)
                .count();
        return Math.toIntExact(worse);
    }

    // How many of the devices would have a blue screen at their usual rate: each one with the chance 1 - e^(-expected).
    public double countExpectedBlueScreenDevices(List<Double> expectedBlueScreens) {
        return expectedBlueScreens.stream()
                .filter(Objects::nonNull)
                .mapToDouble(expected -> 1 - Math.exp(-expected))
                .sum();
    }

    // One device cannot make an update a problem alone.
    public boolean isProblem(List<Double> sortedScores, int blueScreenDeviceCount,
                             double expectedBlueScreenDeviceCount) {
        return isManyWorse(sortedScores)
                || hasBlueScreensBeyondChance(blueScreenDeviceCount, expectedBlueScreenDeviceCount);
    }

    // At least problemWorseShare of the rated devices, and at least problemMinDevices, got worse.
    private boolean isManyWorse(List<Double> sortedScores) {
        int worseDeviceCount = countWorse(sortedScores);
        double minWorseDeviceCount = sortedScores.size() * osUpdateStabilityProperties.getProblemWorseShare();
        return worseDeviceCount >= osUpdateStabilityProperties.getProblemMinDevices()
                && worseDeviceCount >= minWorseDeviceCount;
    }

    // At least problemMinDevices had a blue screen, more than their usual rates make likely.
    private boolean hasBlueScreensBeyondChance(int blueScreenDeviceCount, double expectedBlueScreenDeviceCount) {
        double chance = chanceOfAtLeast(blueScreenDeviceCount, expectedBlueScreenDeviceCount);
        return blueScreenDeviceCount >= osUpdateStabilityProperties.getProblemMinDevices()
                && chance < osUpdateStabilityProperties.getProblemSignificance();
    }

    // Poisson: the chance of `count` or more when `expected` is the usual number.
    private static double chanceOfAtLeast(int count, double expected) {
        double chanceOfFewer = 0;
        double chanceOfExactly = Math.exp(-expected);
        for (int failures = 0; failures < count; failures++) {
            chanceOfFewer += chanceOfExactly;
            chanceOfExactly = chanceOfExactly * expected / (failures + 1);
        }
        return Math.max(0, 1 - chanceOfFewer);
    }
}
