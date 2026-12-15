package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilitySummary.DeviceCounts;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

// Whether a group of devices that installed an update got worse, from the sums the database counted.
@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateRatingStatistics {

    private static final DeviceCounts NO_DEVICES = DeviceCounts.builder().build();

    private final OsUpdateStabilityProperties osUpdateStabilityProperties;

    public boolean hasEnoughRated(DeviceCounts devices) {
        return devices.getRatedDeviceCount() >= osUpdateStabilityProperties.getProblemMinDevices();
    }

    // One device cannot make an update a problem alone.
    public boolean isProblem(DeviceCounts devices) {
        return isManyWorse(devices) || hasBlueScreensBeyondChance(devices);
    }

    // The devices of `all` that are not in `part`: every count is a sum over the devices.
    public DeviceCounts countWithout(DeviceCounts all, DeviceCounts part) {
        DeviceCounts removed = part == null ? NO_DEVICES : part;
        return DeviceCounts.builder()
                .deviceCount(all.getDeviceCount() - removed.getDeviceCount())
                .ratedDeviceCount(all.getRatedDeviceCount() - removed.getRatedDeviceCount())
                .worseDeviceCount(all.getWorseDeviceCount() - removed.getWorseDeviceCount())
                .blueScreenDeviceCount(all.getBlueScreenDeviceCount() - removed.getBlueScreenDeviceCount())
                .expectedBlueScreenDeviceCount(
                        all.getExpectedBlueScreenDeviceCount() - removed.getExpectedBlueScreenDeviceCount())
                .build();
    }

    // At least problemWorseShare of the rated devices, and at least problemMinDevices, got worse.
    private boolean isManyWorse(DeviceCounts devices) {
        int worseDeviceCount = devices.getWorseDeviceCount();
        double minWorseDeviceCount = devices.getRatedDeviceCount() * osUpdateStabilityProperties.getProblemWorseShare();
        return worseDeviceCount >= osUpdateStabilityProperties.getProblemMinDevices()
                && worseDeviceCount >= minWorseDeviceCount;
    }

    // At least problemMinDevices had a blue screen, more than their usual rates make likely.
    private boolean hasBlueScreensBeyondChance(DeviceCounts devices) {
        int blueScreenDeviceCount = devices.getBlueScreenDeviceCount();
        double chance = chanceOfAtLeast(blueScreenDeviceCount, devices.getExpectedBlueScreenDeviceCount());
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
