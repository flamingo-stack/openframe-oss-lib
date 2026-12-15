package com.openframe.data.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

// How the stability of an OS update on a device is rated: the penalties of a failure past the device's usual level,
// and the windows the failures are counted in.
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "openframe.rmm.os-update.stability")
public class OsUpdateStabilityProperties {

    private double blueScreenPenalty = 3;
    private double unexpectedShutdownPenalty = 1.5;
    private double appCrashPenaltyMax = 2;
    // Fewer app crashes after the install are not rated: a few crashes say nothing.
    private int appCrashMinCount = 5;
    // A blue screen or an unexpected shutdown within a day of the install weighs this many times more.
    private double firstDayFactor = 2;
    private double rolledBackMaxScore = 2;
    // A device rated below it counts as worse after the update.
    private double worseThanScore = 7;
    private int collectingOnlineHours = 24;
    private int finalOnlineDays = 7;
    private int afterInstallDays = 14;
    private int baselineDays = 30;
    // A device with fewer days of its own logs before the install is compared with the devices of its OS version.
    private int minBaselineDays = 7;
    // Its peers' rates are averaged over the newest installs of that many records: 2-3 per device and month, so
    // a few hundred devices.
    private int peerBaselineInstalls = 1000;
    // Updates installed within it of each other are installed together: Windows applies them with one restart.
    private Duration sameInstallGap = Duration.ofHours(6);
    // An update is a problem when this share of its rated devices got worse, and at least problemMinDevices...
    private double problemWorseShare = 0.1;
    private int problemMinDevices = 2;
    // ...or when at least problemMinDevices had a blue screen after it, less likely than this at their usual level.
    private double problemSignificance = 0.05;
    // Another update installed together with this one on this share of its devices may be the cause instead.
    private double usuallyInstalledTogetherShare = 0.5;
}
