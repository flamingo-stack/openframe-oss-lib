package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsStabilityBaseline;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReason;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReasonType;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import com.openframe.data.repository.rmm.osupdate.OsUpdateStabilityRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateStabilityServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String OS_VERSION = "11 24H2";
    private static final Instant INSTALLED_AT = Instant.parse("2026-12-01T03:00:00Z");
    private static final Instant LOGS_SINCE = INSTALLED_AT.minus(Duration.ofDays(60));
    private static final String CUMULATIVE_IDENTIFIER = "cu-1:200";
    private static final String CUMULATIVE_TITLE = "2026-12 Cumulative Update for Windows 11 (KB5070001)";
    private static final String DOTNET_IDENTIFIER = "net-1:100";
    private static final String DOTNET_TITLE = "2026-12 Cumulative Update for .NET Framework (KB5070002)";

    @Mock private OsUpdateStabilityRepository osUpdateStabilityRepository;
    @Captor private ArgumentCaptor<Iterable<OsUpdateStability>> savedCaptor;

    private OsUpdateStabilityService osUpdateStabilityService;
    private DeviceOsState deviceOsState;

    @BeforeEach
    void setUp() {
        osUpdateStabilityService = new OsUpdateStabilityService(osUpdateStabilityRepository,
                new OsStabilityFailureWindowCounter(), new OsUpdateStabilityProperties());
        deviceOsState = DeviceOsState.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .organizationId(ORGANIZATION_ID)
                .osVersion(OS_VERSION)
                .build();
    }

    @Test
    void applyReport_fiveMinutesAfterAnInstallOfTwoUpdates_oneStabilityCollectingWithoutScore() {
        // setup
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT),
                install(DOTNET_IDENTIFIER, DOTNET_TITLE, INSTALLED_AT.plus(Duration.ofMinutes(3))));
        DeviceOsReport report = report(history, stabilityReport(List.of(), List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(5)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability)
                .extracting(OsUpdateStability::getTenantId, OsUpdateStability::getMachineId,
                        OsUpdateStability::getOrganizationId, OsUpdateStability::getOsVersion,
                        OsUpdateStability::getIdentifiers, OsUpdateStability::getInstalledAt,
                        OsUpdateStability::getStatus, OsUpdateStability::getScore, OsUpdateStability::getOnlineHours,
                        OsUpdateStability::getClosesAt)
                .containsExactly(TENANT_ID, MACHINE_ID, ORGANIZATION_ID, OS_VERSION,
                        List.of(CUMULATIVE_IDENTIFIER, DOTNET_IDENTIFIER), INSTALLED_AT,
                        OsUpdateStabilityStatus.COLLECTING, null, 1, INSTALLED_AT.plus(Duration.ofDays(14)));
        assertThat(stability.getBaseline())
                .extracting(OsStabilityBaseline::getSystemDays, OsStabilityBaseline::getBlueScreensPerDay,
                        OsStabilityBaseline::isFromPeers)
                .containsExactly(30.0, 0.0, false);
    }

    @Test
    void applyReport_blueScreenHalfAnHourAfterTheInstall_preliminaryAtOnceWithFour() {
        // setup
        List<Instant> blueScreens = List.of(INSTALLED_AT.plus(Duration.ofMinutes(30)));
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport(blueScreens, List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(40)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability.getStatus()).isEqualTo(OsUpdateStabilityStatus.PRELIMINARY);
        assertThat(stability.getScore()).isEqualTo(4.0);
        assertThat(stability.getReasons())
                .extracting(OsUpdateStabilityReason::getType, OsUpdateStabilityReason::getAfterInstall,
                        OsUpdateStabilityReason::getExpected, OsUpdateStabilityReason::getFirstDay,
                        OsUpdateStabilityReason::getPenalty)
                .containsExactly(tuple(OsUpdateStabilityReasonType.BLUE_SCREEN, 1, 0.0, 1, 6.0));
    }

    @Test
    void applyReport_seventhDayOnlineWithoutFailures_finalTen() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.PRELIMINARY, 120, 6,
                INSTALLED_AT.plus(Duration.ofDays(6)));
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport(List.of(), List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(7)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability)
                .extracting(OsUpdateStability::getStatus, OsUpdateStability::getScore,
                        OsUpdateStability::getOnlineDays, OsUpdateStability::getReasons)
                .containsExactly(OsUpdateStabilityStatus.FINAL, 10.0, 7, List.of());
    }

    @Test
    void applyReport_nextInstallThreeDaysLater_earlierOneClosedThereAndTheNextOneOpened() {
        // setup
        Instant nextInstalledAt = INSTALLED_AT.plus(Duration.ofDays(3));
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.PRELIMINARY, 50, 3,
                nextInstalledAt.minus(Duration.ofHours(1)));
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT),
                install(DOTNET_IDENTIFIER, DOTNET_TITLE, nextInstalledAt));
        List<Instant> blueScreens = List.of(nextInstalledAt.plus(Duration.ofMinutes(10)));
        DeviceOsReport report = report(history, stabilityReport(blueScreens, List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, nextInstalledAt.plus(Duration.ofMinutes(20)));

        // verifications
        List<OsUpdateStability> saved = saved();
        assertThat(saved)
                .extracting(OsUpdateStability::getInstalledAt, OsUpdateStability::getClosesAt,
                        OsUpdateStability::getStatus, OsUpdateStability::getScore)
                .containsExactly(
                        tuple(INSTALLED_AT, nextInstalledAt, OsUpdateStabilityStatus.FINAL, 10.0),
                        tuple(nextInstalledAt, nextInstalledAt.plus(Duration.ofDays(14)),
                                OsUpdateStabilityStatus.PRELIMINARY, 4.0));
        assertThat(saved.getFirst().getOnlineHours()).isEqualTo(50);
    }

    @Test
    void applyReport_logsCoverTwoDaysBeforeTheInstall_ratesOfTheDevicesOfTheSameOsVersion() {
        // setup
        OsStabilityBaseline peers = OsStabilityBaseline.builder()
                .blueScreensPerDay(0.5)
                .unexpectedShutdownsPerDay(0.25)
                .appCrashesPerDay(2.0)
                .build();
        when(osUpdateStabilityRepository.averageOwnBaselines(TENANT_ID, OS_VERSION, 7.0)).thenReturn(List.of(peers));
        Instant twoDaysBefore = INSTALLED_AT.minus(Duration.ofDays(2));
        DeviceOsStabilityReport stabilityReport = DeviceOsStabilityReport.builder()
                .since(twoDaysBefore)
                .blueScreens(List.of())
                .unexpectedShutdowns(List.of())
                .appCrashesSince(twoDaysBefore)
                .appCrashes(List.of())
                .build();
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport);

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(5)));

        // verifications
        assertThat(savedOne().getBaseline())
                .extracting(OsStabilityBaseline::getSystemDays, OsStabilityBaseline::getBlueScreensPerDay,
                        OsStabilityBaseline::getUnexpectedShutdownsPerDay, OsStabilityBaseline::getAppCrashesPerDay,
                        OsStabilityBaseline::isFromPeers)
                .containsExactly(2.0, 0.5, 0.25, 2.0, true);
    }

    @Test
    void applyReport_logsCoverTwoDaysAndNoPeer_noFailureExpected() {
        // setup
        Instant twoDaysBefore = INSTALLED_AT.minus(Duration.ofDays(2));
        DeviceOsStabilityReport stabilityReport = DeviceOsStabilityReport.builder()
                .since(twoDaysBefore)
                .blueScreens(List.of(twoDaysBefore.plus(Duration.ofHours(1))))
                .unexpectedShutdowns(List.of())
                .appCrashesSince(twoDaysBefore)
                .appCrashes(List.of())
                .build();
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport);

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(5)));

        // verifications
        assertThat(savedOne().getBaseline())
                .extracting(OsStabilityBaseline::getBlueScreensPerDay, OsStabilityBaseline::isFromPeers)
                .containsExactly(0.0, true);
    }

    @Test
    void applyReport_updateOfTheInstallUninstalledAfterIt_scoreCappedAtTwoAtOnce() {
        // setup
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT),
                historyEntry(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT.plus(Duration.ofMinutes(20)),
                        OsUpdateOperation.UNINSTALL));
        DeviceOsReport report = report(history, stabilityReport(List.of(), List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(30)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability)
                .extracting(OsUpdateStability::getStatus, OsUpdateStability::getScore)
                .containsExactly(OsUpdateStabilityStatus.PRELIMINARY, 2.0);
        assertThat(stability.getReasons())
                .extracting(OsUpdateStabilityReason::getType, OsUpdateStabilityReason::getPenalty)
                .containsExactly(tuple(OsUpdateStabilityReasonType.ROLLED_BACK, 8.0));
    }

    @Test
    void applyReport_manyAppCrashesAfterTheInstall_penaltyCappedAtTwo() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.PRELIMINARY, 30, 2,
                INSTALLED_AT.plus(Duration.ofDays(2)));
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        List<Instant> appCrashes = new ArrayList<>();
        for (int minutes = 1; minutes <= 15; minutes++) {
            appCrashes.add(INSTALLED_AT.plus(Duration.ofMinutes(minutes)));
        }
        DeviceOsStabilityReport stabilityReport = DeviceOsStabilityReport.builder()
                .since(LOGS_SINCE)
                .blueScreens(List.of())
                .unexpectedShutdowns(List.of())
                .appCrashesSince(LOGS_SINCE)
                .appCrashes(appCrashes)
                .build();
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport);

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(2).plusHours(1)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability.getScore()).isEqualTo(8.0);
        assertThat(stability.getReasons())
                .extracting(OsUpdateStabilityReason::getType, OsUpdateStabilityReason::getAfterInstall,
                        OsUpdateStabilityReason::getPenalty)
                .containsExactly(tuple(OsUpdateStabilityReasonType.APP_CRASHES, 15, 2.0));
    }

    @Test
    void applyReport_fewAppCrashesAndUnreadSystemLog_nothingLowersTheScore() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.PRELIMINARY, 30, 2,
                INSTALLED_AT.plus(Duration.ofDays(2)));
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        DeviceOsStabilityReport stabilityReport = DeviceOsStabilityReport.builder()
                .appCrashesSince(LOGS_SINCE)
                .appCrashes(List.of(INSTALLED_AT.plusSeconds(60), INSTALLED_AT.plusSeconds(120)))
                .build();
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport);

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(2).plusHours(1)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability.getScore()).isEqualTo(10.0);
        assertThat(stability.getReasons()).isEmpty();
        assertThat(stability.getAfterInstall().getBlueScreens()).isNull();
    }

    @Test
    void applyReport_windowClosedWhileCollecting_notRated() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.COLLECTING, 3, 2,
                INSTALLED_AT.plus(Duration.ofDays(2)));
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndStatusIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        DeviceOsReport report = report(List.of(), stabilityReport(List.of(), List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(15)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability)
                .extracting(OsUpdateStability::getStatus, OsUpdateStability::getScore,
                        OsUpdateStability::getOnlineHours)
                .containsExactly(OsUpdateStabilityStatus.NOT_RATED, null, 3);
    }

    @Test
    void applyReport_finalStabilityOfTheInstall_neitherReopenedNorChanged() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.FINAL, 200, 8,
                INSTALLED_AT.plus(Duration.ofDays(8)));
        stored.setScore(9.0);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport(List.of(INSTALLED_AT.plus(Duration.ofDays(9))), List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(9)));

        // verifications
        assertThat(saved()).isEmpty();
        assertThat(stored.getScore()).isEqualTo(9.0);
    }

    @Test
    void applyReport_maintenanceFailedAndOldInstalls_noStabilityOpened() {
        // setup
        Instant recent = INSTALLED_AT.minus(Duration.ofDays(1));
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install("defender:1", "Update for Microsoft Defender Antivirus platform (KB4052623)", recent),
                install("msrt:1", "Windows Malicious Software Removal Tool x64 (KB890830)",
                        recent.plus(Duration.ofDays(1).minusHours(1))),
                install("driver:1", "Intel - Display - 31.0.101.5186", INSTALLED_AT),
                failedInstall(INSTALLED_AT.plus(Duration.ofHours(12))),
                install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT.minus(Duration.ofDays(20))));
        DeviceOsReport report = report(history, stabilityReport(List.of(), List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(1)));

        // verifications
        assertThat(saved()).isEmpty();
    }

    @Test
    void applyReport_reportWithoutStabilityBlock_nothingRead() {
        // setup
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                null);

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(5)));

        // verifications
        verifyNoInteractions(osUpdateStabilityRepository);
    }

    private DeviceOsReport report(List<DeviceOsUpdateHistoryEntry> history, DeviceOsStabilityReport stabilityReport) {
        return DeviceOsReport.builder()
                .deviceOsState(deviceOsState)
                .historyEntries(history)
                .stabilityReport(stabilityReport)
                .build();
    }

    private static DeviceOsStabilityReport stabilityReport(List<Instant> blueScreens,
                                                           List<Instant> unexpectedShutdowns) {
        return DeviceOsStabilityReport.builder()
                .windowsIndex(8.1)
                .since(LOGS_SINCE)
                .blueScreens(blueScreens)
                .unexpectedShutdowns(unexpectedShutdowns)
                .appCrashesSince(LOGS_SINCE)
                .appCrashes(List.of())
                .build();
    }

    private static DeviceOsUpdateHistoryEntry install(String identifier, String title, Instant installedAt) {
        return historyEntry(identifier, title, installedAt, OsUpdateOperation.INSTALL);
    }

    private static DeviceOsUpdateHistoryEntry historyEntry(String identifier, String title, Instant installedAt,
                                                           OsUpdateOperation operation) {
        return DeviceOsUpdateHistoryEntry.builder()
                .identifier(identifier)
                .title(title)
                .installedAt(installedAt)
                .operation(operation)
                .result(OsUpdateInstallResult.SUCCEEDED)
                .build();
    }

    private static DeviceOsUpdateHistoryEntry failedInstall(Instant installedAt) {
        return DeviceOsUpdateHistoryEntry.builder()
                .identifier("failed:1")
                .title("2026-12 Security Update (KB5070009)")
                .installedAt(installedAt)
                .operation(OsUpdateOperation.INSTALL)
                .result(OsUpdateInstallResult.FAILED)
                .build();
    }

    private static OsUpdateStability storedStability(OsUpdateStabilityStatus status, int onlineHours, int onlineDays,
                                                     Instant lastReportAt) {
        OsStabilityBaseline baseline = OsStabilityBaseline.builder()
                .systemDays(30)
                .applicationDays(30)
                .blueScreensPerDay(0.0)
                .unexpectedShutdownsPerDay(0.0)
                .appCrashesPerDay(0.0)
                .build();
        return OsUpdateStability.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .identifiers(List.of(CUMULATIVE_IDENTIFIER))
                .installedAt(INSTALLED_AT)
                .baseline(baseline)
                .status(status)
                .onlineHours(onlineHours)
                .onlineDays(onlineDays)
                .lastReportAt(lastReportAt)
                .reasons(List.of())
                .build();
    }

    private List<OsUpdateStability> saved() {
        verify(osUpdateStabilityRepository).saveAll(savedCaptor.capture());
        List<OsUpdateStability> saved = new ArrayList<>();
        savedCaptor.getValue().forEach(saved::add);
        return saved;
    }

    private OsUpdateStability savedOne() {
        List<OsUpdateStability> saved = saved();
        assertThat(saved).hasSize(1);
        return saved.getFirst();
    }
}
