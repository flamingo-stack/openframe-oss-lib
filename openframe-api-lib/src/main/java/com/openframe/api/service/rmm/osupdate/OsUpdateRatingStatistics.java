package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
import com.openframe.data.document.rmm.osupdate.OsStabilityFailures;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

// Counts over the devices that installed an update, each device by its latest install of it.
@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateRatingStatistics {

    private final OsUpdateStabilityProperties osUpdateStabilityProperties;

    public List<Double> findSortedScores(List<OsUpdateStability> devices) {
        return devices.stream()
                .map(OsUpdateStability::getScore)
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

    // A COLLECTING device whose window closed went silent: it will never be rated.
    public int countCollecting(List<OsUpdateStability> devices, Instant now) {
        long collecting = devices.stream()
                .filter(device -> device.getStatus() == OsUpdateStabilityStatus.COLLECTING)
                .filter(device -> device.getClosesAt() == null || device.getClosesAt().isAfter(now))
                .count();
        return Math.toIntExact(collecting);
    }

    public int countBlueScreenDevices(List<OsUpdateStability> devices) {
        long blueScreenDevices = devices.stream()
                .map(OsUpdateStability::getAfterInstall)
                .filter(Objects::nonNull)
                .map(OsStabilityFailures::getBlueScreens)
                .filter(blueScreens -> blueScreens != null && blueScreens > 0)
                .count();
        return Math.toIntExact(blueScreenDevices);
    }

    // How many of the devices would have a blue screen in the same time at their usual rate.
    public double countExpectedBlueScreenDevices(List<OsUpdateStability> devices) {
        return devices.stream()
                .mapToDouble(OsUpdateRatingStatistics::expectedBlueScreens)
                .map(expected -> 1 - Math.exp(-expected))
                .sum();
    }

    public boolean hasEnoughRated(List<OsUpdateStability> devices) {
        return findSortedScores(devices).size() >= osUpdateStabilityProperties.getProblemMinDevices();
    }

    // One device cannot make an update a problem alone.
    public boolean isProblem(List<OsUpdateStability> devices) {
        return isManyWorse(devices) || hasBlueScreensBeyondChance(devices);
    }

    // At least problemWorseShare of the rated devices, and at least problemMinDevices, got worse.
    private boolean isManyWorse(List<OsUpdateStability> devices) {
        List<Double> scores = findSortedScores(devices);
        int worseDeviceCount = countWorse(scores);
        double minWorseDeviceCount = scores.size() * osUpdateStabilityProperties.getProblemWorseShare();
        return worseDeviceCount >= osUpdateStabilityProperties.getProblemMinDevices()
                && worseDeviceCount >= minWorseDeviceCount;
    }

    // At least problemMinDevices had a blue screen, more than their usual rates make likely.
    private boolean hasBlueScreensBeyondChance(List<OsUpdateStability> devices) {
        int blueScreenDeviceCount = countBlueScreenDevices(devices);
        double expectedBlueScreenDeviceCount = countExpectedBlueScreenDevices(devices);
        double chance = chanceOfAtLeast(blueScreenDeviceCount, expectedBlueScreenDeviceCount);
        return blueScreenDeviceCount >= osUpdateStabilityProperties.getProblemMinDevices()
                && chance < osUpdateStabilityProperties.getProblemSignificance();
    }

    private static double expectedBlueScreens(OsUpdateStability stability) {
        OsStabilityBaseline baseline = stability.getBaseline();
        OsStabilityFailures afterInstall = stability.getAfterInstall();
        if (baseline == null || afterInstall == null || baseline.getBlueScreensPerDay() == null) {
            return 0;
        }
        return baseline.getBlueScreensPerDay() * afterInstall.getDays();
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
