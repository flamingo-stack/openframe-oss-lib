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

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

// The stability of each install of OS updates on a device: its failures after the install against the device's usual
// level before it, refreshed from every report until the install is rated for good.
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
    private static final OsStabilityBaseline NO_FAILURES = OsStabilityBaseline.builder()
            .blueScreensPerDay(0.0)
            .unexpectedShutdownsPerDay(0.0)
            .appCrashesPerDay(0.0)
            .build();

    private final OsUpdateStabilityRepository osUpdateStabilityRepository;
    private final OsStabilityFailureWindowCounter osStabilityFailureWindowCounter;
    private final OsUpdateStabilityProperties osUpdateStabilityProperties;

    // Opens the stability of each new install of the report and refreshes the open ones. A report without a stability
    // block changes nothing.
    public void applyReport(DeviceOsReport deviceOsReport, Instant receivedAt) {
        if (deviceOsReport.getStabilityReport() == null) {
            return;
        }
        List<InstallSession> installSessions = findInstallSessions(deviceOsReport.getHistoryEntries());
        Map<Instant, OsUpdateStability> stabilityByInstalledAt =
                findStabilities(deviceOsReport.getDeviceOsState(), installSessions);
        List<OsUpdateStability> refreshedStabilities = new ArrayList<>();
        stabilityByInstalledAt.values().stream()
                .filter(stability -> OPEN_STATUSES.contains(stability.getStatus()))
                .forEach(stability -> {
                    refresh(stability, deviceOsReport, installSessions, receivedAt);
                    refreshedStabilities.add(stability);
                });
        installSessions.stream()
                .filter(installSession -> !stabilityByInstalledAt.containsKey(installSession.getInstalledAt()))
                .filter(installSession -> isWithinAfterInstallDays(installSession, receivedAt))
                .forEach(installSession -> {
                    OsUpdateStability stability = open(installSession, deviceOsReport);
                    refresh(stability, deviceOsReport, installSessions, receivedAt);
                    refreshedStabilities.add(stability);
                });
        osUpdateStabilityRepository.saveAll(refreshedStabilities);
    }


    // The successful installs of OS updates, oldest first, the ones close to each other as one install.
    private List<InstallSession> findInstallSessions(List<DeviceOsUpdateHistoryEntry> historyEntries) {
        List<DeviceOsUpdateHistoryEntry> osInstalls = historyEntries.stream()
                .filter(OsUpdateStabilityService::isOsInstall)
                .sorted(Comparator.comparing(DeviceOsUpdateHistoryEntry::getInstalledAt))
                .toList();
        List<List<DeviceOsUpdateHistoryEntry>> sessions = new ArrayList<>();
        Instant previousInstalledAt = null;
        for (DeviceOsUpdateHistoryEntry osInstall : osInstalls) {
            Instant installedAt = osInstall.getInstalledAt();
            if (previousInstalledAt == null || isNextInstall(previousInstalledAt, installedAt)) {
                sessions.add(new ArrayList<>());
            }
            sessions.getLast().add(osInstall);
            previousInstalledAt = installedAt;
        }
        return sessions.stream()
                .map(InstallSession::of)
                .toList();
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

    private boolean isNextInstall(Instant previousInstalledAt, Instant installedAt) {
        Duration gap = Duration.between(previousInstalledAt, installedAt);
        return gap.compareTo(osUpdateStabilityProperties.getSameInstallGap()) > 0;
    }

    private boolean isWithinAfterInstallDays(InstallSession installSession, Instant receivedAt) {
        Instant oldestRated = receivedAt.minus(afterInstallDuration());
        return installSession.getInstalledAt().isAfter(oldestRated);
    }

    // The stored ones of the report's installs, and the open ones whose install the report no longer names.
    private Map<Instant, OsUpdateStability> findStabilities(DeviceOsState deviceOsState,
                                                           List<InstallSession> installSessions) {
        String tenantId = deviceOsState.getTenantId();
        String machineId = deviceOsState.getMachineId();
        List<Instant> installedAts = installSessions.stream()
                .map(InstallSession::getInstalledAt)
                .toList();
        Map<Instant, OsUpdateStability> stabilityByInstalledAt = new LinkedHashMap<>();
        osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(tenantId, machineId, installedAts)
                .forEach(stability -> stabilityByInstalledAt.put(stability.getInstalledAt(), stability));
        osUpdateStabilityRepository.findByTenantIdAndMachineIdAndStatusIn(tenantId, machineId, OPEN_STATUSES)
                .forEach(stability -> stabilityByInstalledAt.putIfAbsent(stability.getInstalledAt(), stability));
        return stabilityByInstalledAt;
    }


    private OsUpdateStability open(InstallSession installSession, DeviceOsReport deviceOsReport) {
        DeviceOsState deviceOsState = deviceOsReport.getDeviceOsState();
        DeviceOsStabilityReport stabilityReport = deviceOsReport.getStabilityReport();
        Instant installedAt = installSession.getInstalledAt();
        log.info("OS update stability opened machineId={} installedAt={} identifiers={}",
                deviceOsState.getMachineId(), installedAt, installSession.getIdentifiers());
        return OsUpdateStability.builder()
                .tenantId(deviceOsState.getTenantId())
                .machineId(deviceOsState.getMachineId())
                .organizationId(deviceOsState.getOrganizationId())
                .osVersion(deviceOsState.getOsVersion())
                .identifiers(installSession.getIdentifiers())
                .titles(installSession.getTitles())
                .installedAt(installedAt)
                .baseline(toBaseline(deviceOsState, stabilityReport, installedAt))
                .windowsIndexBefore(stabilityReport.getWindowsIndex())
                .status(OsUpdateStabilityStatus.COLLECTING)
                .reasons(List.of())
                .build();
    }

    // The device's own rates over baselineDays before the install. A log that covers too few of them gives the
    // rates of the devices of the same OS version instead.
    private OsStabilityBaseline toBaseline(DeviceOsState deviceOsState, DeviceOsStabilityReport stabilityReport,
                                           Instant installedAt) {
        Instant from = installedAt.minus(Duration.ofDays(osUpdateStabilityProperties.getBaselineDays()));
        double systemDays = osStabilityFailureWindowCounter.coveredDays(stabilityReport.getSince(), from, installedAt);
        double applicationDays =
                osStabilityFailureWindowCounter.coveredDays(stabilityReport.getAppCrashesSince(), from, installedAt);
        boolean ownSystemLog = systemDays >= osUpdateStabilityProperties.getMinBaselineDays();
        boolean ownApplicationLog = applicationDays >= osUpdateStabilityProperties.getMinBaselineDays();
        OsStabilityBaseline peerBaseline = ownSystemLog && ownApplicationLog
                ? NO_FAILURES
                : findPeerBaseline(deviceOsState);
        Instant since = stabilityReport.getSince();
        Instant appCrashesSince = stabilityReport.getAppCrashesSince();
        return OsStabilityBaseline.builder()
                .from(from)
                .to(installedAt)
                .systemDays(systemDays)
                .applicationDays(applicationDays)
                .blueScreensPerDay(ownSystemLog
                        ? ownRate(stabilityReport.getBlueScreens(), since, from, installedAt)
                        : peerBaseline.getBlueScreensPerDay())
                .unexpectedShutdownsPerDay(ownSystemLog
                        ? ownRate(stabilityReport.getUnexpectedShutdowns(), since, from, installedAt)
                        : peerBaseline.getUnexpectedShutdownsPerDay())
                .appCrashesPerDay(ownApplicationLog
                        ? ownRate(stabilityReport.getAppCrashes(), appCrashesSince, from, installedAt)
                        : peerBaseline.getAppCrashesPerDay())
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
        return osUpdateStabilityRepository
                .averageOwnBaselines(deviceOsState.getTenantId(), osVersion, minBaselineDays)
                .stream()
                .findFirst()
                .orElse(NO_FAILURES);
    }


    private void refresh(OsUpdateStability stability, DeviceOsReport deviceOsReport,
                         List<InstallSession> installSessions, Instant receivedAt) {
        DeviceOsStabilityReport stabilityReport = deviceOsReport.getStabilityReport();
        Instant installedAt = stability.getInstalledAt();
        Instant closesAt = toClosesAt(installedAt, installSessions);
        boolean closed = !receivedAt.isBefore(closesAt);
        Instant countedTo = closed ? closesAt : receivedAt;
        stability.setClosesAt(closesAt);
        countOnlineTime(stability, receivedAt, closed);
        stability.setAfterInstall(countAfterInstall(stabilityReport, installedAt, countedTo));
        stability.setWindowsIndexAfter(stabilityReport.getWindowsIndex());
        boolean rolledBack = isRolledBack(stability, deviceOsReport.getHistoryEntries());
        stability.setStatus(toStatus(stability, rolledBack, closed));
        rate(stability, rolledBack);
    }

    // afterInstallDays after the install, or the next install when it comes first: its failures are its own.
    private Instant toClosesAt(Instant installedAt, List<InstallSession> installSessions) {
        Instant afterInstallEnd = installedAt.plus(afterInstallDuration());
        return installSessions.stream()
                .map(InstallSession::getInstalledAt)
                .filter(nextInstalledAt -> nextInstalledAt.isAfter(installedAt))
                .filter(nextInstalledAt -> nextInstalledAt.isBefore(afterInstallEnd))
                .findFirst()
                .orElse(afterInstallEnd);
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
    private OsStabilityFailures countAfterInstall(DeviceOsStabilityReport stabilityReport, Instant installedAt,
                                                  Instant countedTo) {
        OsStabilityFailureWindowCounter counter = osStabilityFailureWindowCounter;
        List<Instant> blueScreens = stabilityReport.getBlueScreens();
        List<Instant> unexpectedShutdowns = stabilityReport.getUnexpectedShutdowns();
        return OsStabilityFailures.builder()
                .to(countedTo)
                .days(counter.days(installedAt, countedTo))
                .blueScreens(counter.count(blueScreens, installedAt, countedTo))
                .unexpectedShutdowns(counter.count(unexpectedShutdowns, installedAt, countedTo))
                .appCrashes(counter.count(stabilityReport.getAppCrashes(), installedAt, countedTo))
                .firstDayBlueScreens(counter.countFirstDay(blueScreens, installedAt, countedTo))
                .firstDayUnexpectedShutdowns(counter.countFirstDay(unexpectedShutdowns, installedAt, countedTo))
                .build();
    }

    // An update of the install was uninstalled after it.
    private static boolean isRolledBack(OsUpdateStability stability, List<DeviceOsUpdateHistoryEntry> historyEntries) {
        return historyEntries.stream()
                .filter(historyEntry -> historyEntry.getOperation() == OsUpdateOperation.UNINSTALL)
                .filter(historyEntry -> stability.getIdentifiers().contains(historyEntry.getIdentifier()))
                .anyMatch(historyEntry -> historyEntry.getInstalledAt().isAfter(stability.getInstalledAt()));
    }


    private OsUpdateStabilityStatus toStatus(OsUpdateStability stability, boolean rolledBack, boolean closed) {
        if (isCollecting(stability, rolledBack)) {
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


    private void rate(OsUpdateStability stability, boolean rolledBack) {
        List<OsUpdateStabilityReason> reasons = new ArrayList<>(
                findFailureReasons(stability.getBaseline(), stability.getAfterInstall()));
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
                                                             OsStabilityFailures afterInstall) {
        return Stream.of(
                        blueScreenReason(baseline, afterInstall),
                        unexpectedShutdownReason(baseline, afterInstall),
                        appCrashReason(baseline, afterInstall))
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
        return toReason(type, afterInstall, expected, firstDay, penalty);
    }

    // Crashes 2 times as often cost 1, 4 times as often 2: a crash-looping program is one problem, not hundreds.
    private Optional<OsUpdateStabilityReason> appCrashReason(OsStabilityBaseline baseline,
                                                             OsStabilityFailures afterInstall) {
        Double perDay = baseline.getAppCrashesPerDay();
        Integer appCrashes = afterInstall.getAppCrashes();
        if (perDay == null || appCrashes == null || appCrashes < osUpdateStabilityProperties.getAppCrashMinCount()) {
            return Optional.empty();
        }
        double expected = perDay * afterInstall.getDays();
        double timesMore = (appCrashes + 1) / (expected + 1);
        double penalty = Math.clamp(log2(timesMore), 0, osUpdateStabilityProperties.getAppCrashPenaltyMax());
        return toReason(OsUpdateStabilityReasonType.APP_CRASHES, appCrashes, expected, null, penalty);
    }

    private static Optional<OsUpdateStabilityReason> toReason(OsUpdateStabilityReasonType type, int afterInstall,
                                                              double expected, Integer firstDay, double penalty) {
        if (penalty <= 0) {
            return Optional.empty();
        }
        OsUpdateStabilityReason reason = OsUpdateStabilityReason.builder()
                .type(type)
                .afterInstall(afterInstall)
                .expected(roundToTenth(expected))
                .firstDay(firstDay)
                .penalty(roundToTenth(penalty))
                .build();
        return Optional.of(reason);
    }

    private static OsUpdateStabilityReason rolledBackReason(double penalty) {
        return OsUpdateStabilityReason.builder()
                .type(OsUpdateStabilityReasonType.ROLLED_BACK)
                .penalty(roundToTenth(penalty))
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

    // Updates installed together. installedAt: of the first, to the millisecond as Mongo keeps it.
    @Value
    private static class InstallSession {

        Instant installedAt;
        List<String> identifiers;
        List<String> titles;

        static InstallSession of(List<DeviceOsUpdateHistoryEntry> osInstalls) {
            Instant installedAt = osInstalls.getFirst().getInstalledAt().truncatedTo(ChronoUnit.MILLIS);
            List<String> identifiers = osInstalls.stream()
                    .map(DeviceOsUpdateHistoryEntry::getIdentifier)
                    .distinct()
                    .toList();
            List<String> titles = osInstalls.stream()
                    .map(DeviceOsUpdateHistoryEntry::getTitle)
                    .distinct()
                    .toList();
            return new InstallSession(installedAt, identifiers, titles);
        }
    }
}
