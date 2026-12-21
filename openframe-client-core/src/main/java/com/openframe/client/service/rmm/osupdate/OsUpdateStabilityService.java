package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
import com.openframe.data.document.rmm.osupdate.OsStabilityFailures;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReason;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReasonType;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import com.openframe.data.repository.rmm.osupdate.OsUpdateStabilityRepository;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.function.SingletonSupplier;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// The stability of each OS update installed on a device: its failures after the restart that applied it against the
// device's usual level before the install, refreshed from every report until the update is rated for good.
@Slf4j
@Service
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateStabilityService {

    private static final Set<OsUpdateStabilityStatus> OPEN_STATUSES =
            EnumSet.of(OsUpdateStabilityStatus.COLLECTING, OsUpdateStabilityStatus.PRELIMINARY);
    private static final String KB = "KB";
    // The Defender platform update and the Malicious Software Removal Tool change nothing about the OS.
    private static final List<String> MAINTENANCE_KBS = List.of("4052623", "890830");
    private static final double TOP_SCORE = 10;
    private static final double LOWEST_SCORE = 1;
    private static final int TOP_PROGRAMS = 3;
    private static final OsStabilityBaseline NO_FAILURES = OsStabilityBaseline.builder()
            .blueScreensPerDay(0.0)
            .unexpectedShutdownsPerDay(0.0)
            .appCrashesPerDay(0.0)
            .build();

    private final OsUpdateStabilityRepository osUpdateStabilityRepository;
    private final OsStabilityFailureWindowCounter osStabilityFailureWindowCounter;
    private final OsUpdateStabilityProperties osUpdateStabilityProperties;

    // Opens the stability of each new install of the report and refreshes the open ones. A report without a stability
    // block changes nothing. Returns the installs to tell the owners about in one notification: empty while the device
    // is still unstable from one they were told about.
    public List<OsUpdateStability> applyReport(DeviceOsReport deviceOsReport, Instant receivedAt) {
        if (deviceOsReport.getStabilityReport() == null) {
            return List.of();
        }
        List<InstallBatch> installBatches = findInstallBatches(deviceOsReport.getHistoryEntries());
        Map<InstallKey, OsUpdateStability> stabilityByInstall =
                findStabilities(deviceOsReport.getDeviceOsState(), installBatches);
        List<OsUpdateStability> openStabilities = stabilityByInstall.values().stream()
                .filter(stability -> OPEN_STATUSES.contains(stability.getStatus()))
                .toList();
        // One install after another of the same report would ask the same peers.
        DeviceOsState deviceOsState = deviceOsReport.getDeviceOsState();
        Supplier<OsStabilityBaseline> peerBaseline = SingletonSupplier.of(() -> findPeerBaseline(deviceOsState));
        List<OsUpdateStability> newStabilities = installBatches.stream()
                .flatMap(installBatch -> installBatch.getOsInstalls().stream())
                .filter(osInstall -> !stabilityByInstall.containsKey(InstallKey.of(osInstall)))
                .filter(osInstall -> isWithinAfterInstallDays(osInstall, receivedAt))
                .map(osInstall -> open(osInstall, deviceOsReport, peerBaseline))
                .toList();
        List<OsUpdateStability> refreshedStabilities = Stream.concat(openStabilities.stream(), newStabilities.stream())
                .toList();
        refreshedStabilities.forEach(stability -> refresh(stability, deviceOsReport, installBatches, receivedAt));
        List<OsUpdateStability> newlyUnstable = refreshedStabilities.stream()
                .filter(stability -> isUnstable(stability) && stability.getUnstableNotifiedAt() == null)
                .toList();
        boolean stillUnstable = !newlyUnstable.isEmpty()
                && isStillUnstable(deviceOsState, newlyUnstable, refreshedStabilities);
        // WARNING: marked and saved before the notification goes out: the versioned save lets only one of two
        // concurrent reports of the device tell the owners. Telling first would send it twice. Installs rated
        // unstable while the device still is are marked too, so they are never told later.
        newlyUnstable.forEach(stability -> stability.setUnstableNotifiedAt(receivedAt));
        osUpdateStabilityRepository.saveAll(refreshedStabilities);
        return stillUnstable ? List.of() : newlyUnstable;
    }

    private boolean isUnstable(OsUpdateStability stability) {
        Double score = stability.getScore();
        return score != null && score < osUpdateStabilityProperties.getWorseThanScore();
    }

    // The owners were told about an install that still scores below worseThanScore and whose afterInstallDays the new
    // ones were installed within. A told install scored back up, or one afterInstallDays before them, ended it.
    private boolean isStillUnstable(DeviceOsState deviceOsState, List<OsUpdateStability> newlyUnstable,
                                    List<OsUpdateStability> refreshedStabilities) {
        Instant firstInstalledAt = newlyUnstable.stream()
                .map(OsUpdateStability::getInstalledAt)
                .min(Comparator.naturalOrder())
                .orElseThrow();
        Instant toldSince = firstInstalledAt.minus(afterInstallDuration());
        Map<String, OsUpdateStability> refreshedById = refreshedStabilities.stream()
                .filter(stability -> stability.getId() != null)
                .collect(Collectors.toMap(OsUpdateStability::getId, stability -> stability));
        return osUpdateStabilityRepository
                .findByTenantIdAndMachineIdAndUnstableNotifiedAtIsNotNullAndInstalledAtAfter(
                        deviceOsState.getTenantId(), deviceOsState.getMachineId(), toldSince)
                .stream()
                .map(told -> refreshedById.getOrDefault(told.getId(), told))
                .anyMatch(this::isUnstable);
    }


    // The successful installs of OS updates, oldest first, in batches: each install follows the one before it by at
    // most sameInstallGap.
    private List<InstallBatch> findInstallBatches(List<DeviceOsUpdateHistoryEntry> historyEntries) {
        List<DeviceOsUpdateHistoryEntry> osInstalls = historyEntries.stream()
                .filter(OsUpdateStabilityService::isOsInstall)
                .sorted(Comparator.comparing(DeviceOsUpdateHistoryEntry::getInstalledAt))
                .toList();
        Set<InstallKey> seenInstalls = new HashSet<>();
        List<List<DeviceOsUpdateHistoryEntry>> batches = new ArrayList<>();
        for (DeviceOsUpdateHistoryEntry osInstall : osInstalls) {
            if (seenInstalls.add(InstallKey.of(osInstall))) {
                addToBatch(batches, osInstall);
            }
        }
        return batches.stream()
                .map(InstallBatch::new)
                .toList();
    }

    private void addToBatch(List<List<DeviceOsUpdateHistoryEntry>> batches, DeviceOsUpdateHistoryEntry osInstall) {
        Instant installedAt = osInstall.getInstalledAt();
        Instant previousInstalledAt = batches.isEmpty() ? null : batches.getLast().getLast().getInstalledAt();
        boolean startsNewBatch = previousInstalledAt == null || isNextBatch(previousInstalledAt, installedAt);
        if (startsNewBatch) {
            batches.add(new ArrayList<>());
        }
        batches.getLast().add(osInstall);
    }

    // A KB that is not maintenance, as the agent tells its last OS install.
    private static boolean isOsInstall(DeviceOsUpdateHistoryEntry historyEntry) {
        String title = historyEntry.getTitle();
        return historyEntry.getOperation() == OsUpdateOperation.INSTALL
                && historyEntry.getResult() == OsUpdateInstallResult.SUCCEEDED
                && title != null
                && title.contains(KB)
                && MAINTENANCE_KBS.stream().noneMatch(title::contains);
    }

    private boolean isNextBatch(Instant previousInstalledAt, Instant installedAt) {
        Duration gap = Duration.between(previousInstalledAt, installedAt);
        return gap.compareTo(osUpdateStabilityProperties.getSameInstallGap()) > 0;
    }

    private boolean isWithinAfterInstallDays(DeviceOsUpdateHistoryEntry osInstall, Instant receivedAt) {
        Instant oldestRated = receivedAt.minus(afterInstallDuration());
        return osInstall.getInstalledAt().isAfter(oldestRated);
    }

    // The stored ones of the report's installs, and the open ones whose install the report no longer names.
    private Map<InstallKey, OsUpdateStability> findStabilities(DeviceOsState deviceOsState,
                                                              List<InstallBatch> installBatches) {
        String tenantId = deviceOsState.getTenantId();
        String machineId = deviceOsState.getMachineId();
        List<Instant> installedAts = installBatches.stream()
                .flatMap(installBatch -> installBatch.getOsInstalls().stream())
                .map(osInstall -> toMillis(osInstall.getInstalledAt()))
                .distinct()
                .toList();
        Map<InstallKey, OsUpdateStability> stabilityByInstall = new LinkedHashMap<>();
        osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(tenantId, machineId, installedAts)
                .forEach(stability -> stabilityByInstall.put(InstallKey.of(stability), stability));
        osUpdateStabilityRepository.findByTenantIdAndMachineIdAndStatusIn(tenantId, machineId, OPEN_STATUSES)
                .forEach(stability -> stabilityByInstall.putIfAbsent(InstallKey.of(stability), stability));
        return stabilityByInstall;
    }


    private OsUpdateStability open(DeviceOsUpdateHistoryEntry osInstall, DeviceOsReport deviceOsReport,
                                   Supplier<OsStabilityBaseline> peerBaseline) {
        DeviceOsState deviceOsState = deviceOsReport.getDeviceOsState();
        DeviceOsStabilityReport stabilityReport = deviceOsReport.getStabilityReport();
        Instant installedAt = toMillis(osInstall.getInstalledAt());
        log.info("OS update stability opened machineId={} identifier={} installedAt={}",
                deviceOsState.getMachineId(), osInstall.getIdentifier(), installedAt);
        return OsUpdateStability.builder()
                .tenantId(deviceOsState.getTenantId())
                .machineId(deviceOsState.getMachineId())
                .organizationId(deviceOsState.getOrganizationId())
                .osVersion(deviceOsState.getOsVersion())
                .identifier(osInstall.getIdentifier())
                .title(osInstall.getTitle())
                .installedTogether(List.of())
                .installedAt(installedAt)
                .baseline(toBaseline(stabilityReport, installedAt, peerBaseline))
                .windowsIndexBefore(stabilityReport.getWindowsIndex())
                .status(OsUpdateStabilityStatus.COLLECTING)
                .reasons(List.of())
                .build();
    }

    // The device's own rates over baselineDays before the install. A log that covers too few of them gives the
    // rates of the devices of the same OS version instead.
    private OsStabilityBaseline toBaseline(DeviceOsStabilityReport stabilityReport, Instant installedAt,
                                           Supplier<OsStabilityBaseline> peerBaseline) {
        Instant from = installedAt.minus(Duration.ofDays(osUpdateStabilityProperties.getBaselineDays()));
        double systemDays = osStabilityFailureWindowCounter.coveredDays(stabilityReport.getSince(), from, installedAt);
        double applicationDays =
                osStabilityFailureWindowCounter.coveredDays(stabilityReport.getAppCrashesSince(), from, installedAt);
        boolean ownSystemLog = systemDays >= osUpdateStabilityProperties.getMinBaselineDays();
        boolean ownApplicationLog = applicationDays >= osUpdateStabilityProperties.getMinBaselineDays();
        OsStabilityBaseline peers = ownSystemLog && ownApplicationLog
                ? NO_FAILURES
                : peerBaseline.get();
        Instant since = stabilityReport.getSince();
        Instant appCrashesSince = stabilityReport.getAppCrashesSince();
        return OsStabilityBaseline.builder()
                .from(from)
                .to(installedAt)
                .systemDays(systemDays)
                .applicationDays(applicationDays)
                .blueScreensPerDay(ownSystemLog
                        ? ownRate(stabilityReport.getBlueScreens(), since, from, installedAt)
                        : peers.getBlueScreensPerDay())
                .unexpectedShutdownsPerDay(ownSystemLog
                        ? ownRate(stabilityReport.getUnexpectedShutdowns(), since, from, installedAt)
                        : peers.getUnexpectedShutdownsPerDay())
                .appCrashesPerDay(ownApplicationLog
                        ? ownRate(crashTimes(stabilityReport), appCrashesSince, from, installedAt)
                        : peers.getAppCrashesPerDay())
                .fromPeers(!ownSystemLog || !ownApplicationLog)
                .build();
    }

    // since: not null, the log covers enough days.
    private Double ownRate(List<Instant> failures, Instant since, Instant from, Instant to) {
        Instant coveredFrom = since.isAfter(from) ? since : from;
        Integer count = osStabilityFailureWindowCounter.count(failures, coveredFrom, to);
        double days = osStabilityFailureWindowCounter.days(coveredFrom, to);
        return osStabilityFailureWindowCounter.perDay(count, days);
    }

    // No device of the OS version with its own baseline = no failure is expected.
    private OsStabilityBaseline findPeerBaseline(DeviceOsState deviceOsState) {
        String osVersion = deviceOsState.getOsVersion();
        if (osVersion == null) {
            return NO_FAILURES;
        }
        double minBaselineDays = osUpdateStabilityProperties.getMinBaselineDays();
        int peerBaselineInstalls = osUpdateStabilityProperties.getPeerBaselineInstalls();
        return osUpdateStabilityRepository
                .averageOwnBaselines(deviceOsState.getTenantId(), osVersion, minBaselineDays, peerBaselineInstalls)
                .stream()
                .findFirst()
                .orElse(NO_FAILURES);
    }


    private void refresh(OsUpdateStability stability, DeviceOsReport deviceOsReport,
                         List<InstallBatch> installBatches, Instant receivedAt) {
        DeviceOsStabilityReport stabilityReport = deviceOsReport.getStabilityReport();
        Optional<InstallBatch> installBatch = findInstallBatch(stability, installBatches);
        installBatch.ifPresent(batch -> stability.setInstalledTogether(batch.findOthers(stability.getIdentifier())));
        Instant batchStart = installBatch
                .map(InstallBatch::getFirstInstalledAt)
                .orElse(stability.getInstalledAt());
        Instant closesAt = toClosesAt(stability.getInstalledAt(), batchStart, installBatches);
        boolean closed = !receivedAt.isBefore(closesAt);
        Instant countedTo = closed ? closesAt : receivedAt;
        stability.setClosesAt(closesAt);
        recordBoot(stability, stabilityReport.getLastBootAt());
        boolean applied = isApplied(stability, stabilityReport);
        // Not applied yet: an empty window, nothing is counted.
        Instant countedFrom = applied ? toWindowStart(stability, stabilityReport) : countedTo;
        if (applied) {
            countOnlineTime(stability, receivedAt, closed);
        }
        OsStabilityFailures counted = countAfterInstall(stabilityReport, countedFrom, countedTo);
        stability.setAfterInstall(keepCountedBefore(stability.getAfterInstall(), counted, stabilityReport, countedFrom));
        stability.setWindowsIndexAfter(stabilityReport.getWindowsIndex());
        boolean rolledBack = isRolledBack(stability, deviceOsReport.getHistoryEntries());
        stability.setStatus(toStatus(stability, applied, rolledBack, closed));
        List<String> topPrograms = findTopPrograms(stabilityReport.getAppCrashes(), countedFrom, countedTo);
        rate(stability, rolledBack, topPrograms);
    }

    private static Optional<InstallBatch> findInstallBatch(OsUpdateStability stability,
                                                           List<InstallBatch> installBatches) {
        InstallKey installKey = InstallKey.of(stability);
        return installBatches.stream()
                .filter(installBatch -> installBatch.contains(installKey))
                .findFirst();
    }

    // afterInstallDays after the first install of the batch, or the next batch when it comes first: its failures are
    // its own. The updates of one batch so share one window.
    private Instant toClosesAt(Instant installedAt, Instant batchStart, List<InstallBatch> installBatches) {
        Instant afterInstallEnd = batchStart.plus(afterInstallDuration());
        return installBatches.stream()
                .map(InstallBatch::getFirstInstalledAt)
                .filter(nextInstalledAt -> nextInstalledAt.isAfter(installedAt))
                .filter(nextInstalledAt -> nextInstalledAt.isBefore(afterInstallEnd))
                .findFirst()
                .orElse(afterInstallEnd);
    }

    // The first start of Windows seen after the install applied the update; a later one changes nothing.
    private static void recordBoot(OsUpdateStability stability, Instant lastBootAt) {
        boolean applyingBoot = stability.getBootedAt() == null
                && lastBootAt != null
                && !lastBootAt.isBefore(stability.getInstalledAt())
                && lastBootAt.isBefore(stability.getClosesAt());
        if (applyingBoot) {
            stability.setBootedAt(lastBootAt);
        }
    }

    // A device that cannot tell its last start counts from the install.
    private static boolean isApplied(OsUpdateStability stability, DeviceOsStabilityReport stabilityReport) {
        return stability.getBootedAt() != null || stabilityReport.getLastBootAt() == null;
    }

    // A blue screen or an unexpected shutdown is written at the start that follows it, so one after the install is a
    // start too: a blue-screen loop within an hour shows only its last start in lastBootAt.
    private static Instant toWindowStart(OsUpdateStability stability, DeviceOsStabilityReport stabilityReport) {
        Instant bootedAt = stability.getBootedAt();
        Instant installedAt = stability.getInstalledAt();
        if (bootedAt == null) {
            return installedAt;
        }
        return Stream.of(stabilityReport.getBlueScreens(), stabilityReport.getUnexpectedShutdowns())
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(failedAt -> !failedAt.isBefore(installedAt))
                .filter(failedAt -> failedAt.isBefore(bootedAt))
                .min(Comparator.naturalOrder())
                .orElse(bootedAt);
    }

    // A report in a new hour or a new day counts one more of them: the device was on.
    private static void countOnlineTime(OsUpdateStability stability, Instant receivedAt, boolean closed) {
        if (closed) {
            return;
        }
        Instant lastReportAt = stability.getLastReportAt();
        if (lastReportAt == null || isNewPeriod(lastReportAt, receivedAt, ChronoUnit.HOURS)) {
            stability.setOnlineHours(stability.getOnlineHours() + 1);
        }
        if (lastReportAt == null || isNewPeriod(lastReportAt, receivedAt, ChronoUnit.DAYS)) {
            stability.setOnlineDays(stability.getOnlineDays() + 1);
        }
        stability.setLastReportAt(receivedAt);
    }

    private static boolean isNewPeriod(Instant lastReportAt, Instant receivedAt, ChronoUnit period) {
        return !lastReportAt.truncatedTo(period).equals(receivedAt.truncatedTo(period));
    }

    // Recounted from each report: the report holds the whole 90 days every time.
    private OsStabilityFailures countAfterInstall(DeviceOsStabilityReport stabilityReport, Instant countedFrom,
                                                  Instant countedTo) {
        OsStabilityFailureWindowCounter counter = osStabilityFailureWindowCounter;
        List<Instant> blueScreens = stabilityReport.getBlueScreens();
        List<Instant> unexpectedShutdowns = stabilityReport.getUnexpectedShutdowns();
        List<Instant> appCrashes = crashTimes(stabilityReport);
        return OsStabilityFailures.builder()
                .to(countedTo)
                .days(counter.days(countedFrom, countedTo))
                .blueScreens(counter.count(blueScreens, countedFrom, countedTo))
                .unexpectedShutdowns(counter.count(unexpectedShutdowns, countedFrom, countedTo))
                .appCrashes(counter.count(appCrashes, countedFrom, countedTo))
                .firstDayBlueScreens(counter.countFirstDay(blueScreens, countedFrom, countedTo))
                .firstDayUnexpectedShutdowns(counter.countFirstDay(unexpectedShutdowns, countedFrom, countedTo))
                .build();
    }

    // WARNING: a log that could not be read, or was cleared after countedFrom, does not see failures counted from an
    // earlier report: taken as it is, it erases them and finalizes a perfect score over a blue screen.
    private static OsStabilityFailures keepCountedBefore(OsStabilityFailures stored, OsStabilityFailures counted,
                                                         DeviceOsStabilityReport stabilityReport, Instant countedFrom) {
        if (stored == null) {
            return counted;
        }
        if (!isWholeFrom(stabilityReport.getSince(), countedFrom)) {
            counted.setBlueScreens(larger(stored.getBlueScreens(), counted.getBlueScreens()));
            counted.setUnexpectedShutdowns(larger(stored.getUnexpectedShutdowns(), counted.getUnexpectedShutdowns()));
            counted.setFirstDayBlueScreens(larger(stored.getFirstDayBlueScreens(), counted.getFirstDayBlueScreens()));
            counted.setFirstDayUnexpectedShutdowns(
                    larger(stored.getFirstDayUnexpectedShutdowns(), counted.getFirstDayUnexpectedShutdowns()));
        }
        if (!isWholeFrom(stabilityReport.getAppCrashesSince(), countedFrom)) {
            counted.setAppCrashes(larger(stored.getAppCrashes(), counted.getAppCrashes()));
        }
        return counted;
    }

    private static boolean isWholeFrom(Instant since, Instant countedFrom) {
        return since != null && !since.isAfter(countedFrom);
    }

    // Null = unknown: the other count wins.
    private static Integer larger(Integer stored, Integer counted) {
        if (stored == null || counted == null) {
            return stored == null ? counted : stored;
        }
        return Math.max(stored, counted);
    }

    // A null list stays null: the Application log could not be read.
    private static List<Instant> crashTimes(DeviceOsStabilityReport stabilityReport) {
        List<DeviceOsAppCrash> appCrashes = stabilityReport.getAppCrashes();
        if (appCrashes == null) {
            return null;
        }
        return appCrashes.stream()
                .map(DeviceOsAppCrash::getAt)
                .toList();
    }

    // The programs that crashed most in [countedFrom, countedTo), most crashes first, then by name.
    private List<String> findTopPrograms(List<DeviceOsAppCrash> appCrashes, Instant countedFrom, Instant countedTo) {
        if (appCrashes == null) {
            return List.of();
        }
        OsStabilityFailureWindowCounter counter = osStabilityFailureWindowCounter;
        Map<String, Long> crashesByProgram = appCrashes.stream()
                .filter(appCrash -> appCrash.getProgram() != null)
                .filter(appCrash -> counter.isInWindow(appCrash.getAt(), countedFrom, countedTo))
                .collect(Collectors.groupingBy(DeviceOsAppCrash::getProgram, Collectors.counting()));
        Comparator<Map.Entry<String, Long>> mostCrashesFirst = Map.Entry.<String, Long>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey());
        return crashesByProgram.entrySet().stream()
                .sorted(mostCrashesFirst)
                .limit(TOP_PROGRAMS)
                .map(Map.Entry::getKey)
                .toList();
    }

    // The update was uninstalled after this install of it. A failed uninstall left it installed.
    private static boolean isRolledBack(OsUpdateStability stability, List<DeviceOsUpdateHistoryEntry> historyEntries) {
        return historyEntries.stream()
                .filter(historyEntry -> historyEntry.getOperation() == OsUpdateOperation.UNINSTALL)
                .filter(historyEntry -> historyEntry.getResult() == OsUpdateInstallResult.SUCCEEDED)
                .filter(historyEntry -> stability.getIdentifier().equals(historyEntry.getIdentifier()))
                .anyMatch(historyEntry -> historyEntry.getInstalledAt().isAfter(stability.getInstalledAt()));
    }


    // Not applied yet = installed, but Windows has not restarted since: nothing to rate.
    private OsUpdateStabilityStatus toStatus(OsUpdateStability stability, boolean applied, boolean rolledBack,
                                             boolean closed) {
        if (!applied || isCollecting(stability, rolledBack)) {
            return closed ? OsUpdateStabilityStatus.NOT_RATED : OsUpdateStabilityStatus.COLLECTING;
        }
        boolean longEnough = stability.getOnlineDays() >= osUpdateStabilityProperties.getFinalOnlineDays();
        return closed || longEnough ? OsUpdateStabilityStatus.FINAL : OsUpdateStabilityStatus.PRELIMINARY;
    }

    private boolean isCollecting(OsUpdateStability stability, boolean rolledBack) {
        boolean enoughOnlineHours =
                stability.getOnlineHours() >= osUpdateStabilityProperties.getCollectingOnlineHours();
        return !enoughOnlineHours && !hasSystemFailure(stability.getAfterInstall()) && !rolledBack;
    }

    private static boolean hasSystemFailure(OsStabilityFailures afterInstall) {
        return isPositive(afterInstall.getBlueScreens()) || isPositive(afterInstall.getUnexpectedShutdowns());
    }

    private static boolean isPositive(Integer count) {
        return count != null && count > 0;
    }


    private void rate(OsUpdateStability stability, boolean rolledBack, List<String> topPrograms) {
        List<OsUpdateStabilityReason> reasons = new ArrayList<>(
                findFailureReasons(stability.getBaseline(), stability.getAfterInstall(), topPrograms));
        OsUpdateStabilityStatus status = stability.getStatus();
        if (status == OsUpdateStabilityStatus.COLLECTING || status == OsUpdateStabilityStatus.NOT_RATED) {
            stability.setScore(null);
            stability.setReasons(reasons);
            return;
        }
        double penalties = reasons.stream()
                .mapToDouble(OsUpdateStabilityReason::getPenalty)
                .sum();
        double score = Math.clamp(TOP_SCORE - penalties, LOWEST_SCORE, TOP_SCORE);
        if (rolledBack) {
            double cappedScore = Math.min(score, osUpdateStabilityProperties.getRolledBackMaxScore());
            reasons.add(rolledBackReason(score - cappedScore));
            score = cappedScore;
        }
        stability.setScore(roundToTenth(score));
        stability.setReasons(reasons);
    }

    private List<OsUpdateStabilityReason> findFailureReasons(OsStabilityBaseline baseline,
                                                             OsStabilityFailures afterInstall,
                                                             List<String> topPrograms) {
        return Stream.of(
                        blueScreenReason(baseline, afterInstall),
                        unexpectedShutdownReason(baseline, afterInstall),
                        appCrashReason(baseline, afterInstall, topPrograms))
                .flatMap(Optional::stream)
                .toList();
    }

    private Optional<OsUpdateStabilityReason> blueScreenReason(OsStabilityBaseline baseline,
                                                               OsStabilityFailures afterInstall) {
        return systemFailureReason(OsUpdateStabilityReasonType.BLUE_SCREEN, baseline.getBlueScreensPerDay(),
                afterInstall.getBlueScreens(), afterInstall.getFirstDayBlueScreens(), afterInstall.getDays(),
                osUpdateStabilityProperties.getBlueScreenPenalty());
    }

    private Optional<OsUpdateStabilityReason> unexpectedShutdownReason(OsStabilityBaseline baseline,
                                                                       OsStabilityFailures afterInstall) {
        return systemFailureReason(OsUpdateStabilityReasonType.UNEXPECTED_SHUTDOWN,
                baseline.getUnexpectedShutdownsPerDay(), afterInstall.getUnexpectedShutdowns(),
                afterInstall.getFirstDayUnexpectedShutdowns(), afterInstall.getDays(),
                osUpdateStabilityProperties.getUnexpectedShutdownPenalty());
    }

    // Each failure past the expected ones costs penaltyPerFailure; the ones within a day of the install cost
    // firstDayFactor times more: an update that does not boot fails there.
    private Optional<OsUpdateStabilityReason> systemFailureReason(OsUpdateStabilityReasonType type, Double perDay,
                                                                  Integer afterInstall, Integer firstDay, double days,
                                                                  double penaltyPerFailure) {
        if (perDay == null || afterInstall == null || firstDay == null) {
            return Optional.empty();
        }
        double expected = perDay * days;
        double excess = Math.max(0, afterInstall - expected);
        double firstDayExcess = Math.min(firstDay, excess);
        double firstDayExtra = firstDayExcess * (osUpdateStabilityProperties.getFirstDayFactor() - 1);
        double penalty = penaltyPerFailure * (excess + firstDayExtra);
        return toReason(type, afterInstall, expected, firstDay, penalty, List.of());
    }

    // Crashes 2 times as often cost 1, 4 times as often 2: a crash-looping program is one problem, not hundreds.
    private Optional<OsUpdateStabilityReason> appCrashReason(OsStabilityBaseline baseline,
                                                             OsStabilityFailures afterInstall,
                                                             List<String> topPrograms) {
        Double perDay = baseline.getAppCrashesPerDay();
        Integer appCrashes = afterInstall.getAppCrashes();
        if (perDay == null || appCrashes == null || appCrashes < osUpdateStabilityProperties.getAppCrashMinCount()) {
            return Optional.empty();
        }
        double expected = perDay * afterInstall.getDays();
        double timesMore = (appCrashes + 1) / (expected + 1);
        double penalty = Math.clamp(log2(timesMore), 0, osUpdateStabilityProperties.getAppCrashPenaltyMax());
        return toReason(OsUpdateStabilityReasonType.APP_CRASHES, appCrashes, expected, null, penalty, topPrograms);
    }

    private static Optional<OsUpdateStabilityReason> toReason(OsUpdateStabilityReasonType type, int afterInstall,
                                                              double expected, Integer firstDay, double penalty,
                                                              List<String> programs) {
        if (penalty <= 0) {
            return Optional.empty();
        }
        return Optional.of(OsUpdateStabilityReason.builder()
                .type(type)
                .afterInstall(afterInstall)
                .expected(roundToTenth(expected))
                .firstDay(firstDay)
                .penalty(roundToTenth(penalty))
                .programs(programs)
                .build());
    }

    private static OsUpdateStabilityReason rolledBackReason(double penalty) {
        return OsUpdateStabilityReason.builder()
                .type(OsUpdateStabilityReasonType.ROLLED_BACK)
                .penalty(roundToTenth(penalty))
                .programs(List.of())
                .build();
    }

    private Duration afterInstallDuration() {
        return Duration.ofDays(osUpdateStabilityProperties.getAfterInstallDays());
    }

    private static double log2(double value) {
        return Math.log(value) / Math.log(2);
    }

    private static double roundToTenth(double value) {
        return Math.round(value * 10) / 10.0;
    }

    // As Mongo keeps it.
    private static Instant toMillis(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MILLIS);
    }

    @Value
    private static class InstallKey {

        String identifier;
        Instant installedAt;

        static InstallKey of(DeviceOsUpdateHistoryEntry osInstall) {
            Instant installedAt = toMillis(osInstall.getInstalledAt());
            return new InstallKey(osInstall.getIdentifier(), installedAt);
        }

        static InstallKey of(OsUpdateStability stability) {
            return new InstallKey(stability.getIdentifier(), stability.getInstalledAt());
        }
    }

    // Installs that follow each other closely enough to be applied by one restart.
    @Value
    private static class InstallBatch {

        List<DeviceOsUpdateHistoryEntry> osInstalls;

        Instant getFirstInstalledAt() {
            return toMillis(osInstalls.getFirst().getInstalledAt());
        }

        boolean contains(InstallKey installKey) {
            return osInstalls.stream()
                    .anyMatch(osInstall -> InstallKey.of(osInstall).equals(installKey));
        }

        List<String> findOthers(String identifier) {
            return osInstalls.stream()
                    .map(DeviceOsUpdateHistoryEntry::getIdentifier)
                    .filter(otherIdentifier -> !otherIdentifier.equals(identifier))
                    .distinct()
                    .toList();
        }
    }
}
