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
    void applyReport_fiveMinutesAfterTwoUpdatesInstalledTogether_oneCollectingStabilityEachNamingTheOther() {
        // setup
        Instant dotnetInstalledAt = INSTALLED_AT.plus(Duration.ofMinutes(3));
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT),
                install(DOTNET_IDENTIFIER, DOTNET_TITLE, dotnetInstalledAt));
        DeviceOsReport report = report(history, stabilityReport(List.of(), List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(5)));

        // verifications
        List<OsUpdateStability> saved = saved();
        assertThat(saved)
                .extracting(OsUpdateStability::getTenantId, OsUpdateStability::getMachineId,
                        OsUpdateStability::getOrganizationId, OsUpdateStability::getOsVersion,
                        OsUpdateStability::getIdentifier, OsUpdateStability::getTitle,
                        OsUpdateStability::getInstalledTogether, OsUpdateStability::getInstalledAt,
                        OsUpdateStability::getStatus, OsUpdateStability::getScore, OsUpdateStability::getOnlineHours,
                        OsUpdateStability::getClosesAt)
                .containsExactly(
                        tuple(TENANT_ID, MACHINE_ID, ORGANIZATION_ID, OS_VERSION, CUMULATIVE_IDENTIFIER,
                                CUMULATIVE_TITLE, List.of(DOTNET_IDENTIFIER), INSTALLED_AT,
                                OsUpdateStabilityStatus.COLLECTING, null, 1, INSTALLED_AT.plus(Duration.ofDays(14))),
                        tuple(TENANT_ID, MACHINE_ID, ORGANIZATION_ID, OS_VERSION, DOTNET_IDENTIFIER,
                                DOTNET_TITLE, List.of(CUMULATIVE_IDENTIFIER), dotnetInstalledAt,
                                OsUpdateStabilityStatus.COLLECTING, null, 1, INSTALLED_AT.plus(Duration.ofDays(14))));
        assertThat(saved.getFirst().getBaseline())
                .extracting(OsStabilityBaseline::getSystemDays, OsStabilityBaseline::getBlueScreensPerDay,
                        OsStabilityBaseline::isFromPeers)
                .containsExactly(30.0, 0.0, false);
    }

    @Test
    void applyReport_secondUpdateOfTheBatchSeenInALaterReport_bothRatedAndNamingEachOther() {
        // setup
        Instant dotnetInstalledAt = INSTALLED_AT.plus(Duration.ofHours(2));
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.COLLECTING, 1, 1,
                INSTALLED_AT.plus(Duration.ofMinutes(30)));
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT),
                install(DOTNET_IDENTIFIER, DOTNET_TITLE, dotnetInstalledAt));
        Instant bootedAt = dotnetInstalledAt.plus(Duration.ofMinutes(10));
        List<Instant> blueScreens = List.of(bootedAt.plus(Duration.ofMinutes(20)));
        DeviceOsReport report = report(history, stabilityReport(blueScreens, List.of(), bootedAt));

        // execution
        osUpdateStabilityService.applyReport(report, bootedAt.plus(Duration.ofHours(1)));

        // verifications
        assertThat(saved())
                .extracting(OsUpdateStability::getIdentifier, OsUpdateStability::getInstalledTogether,
                        OsUpdateStability::getBootedAt, OsUpdateStability::getClosesAt,
                        OsUpdateStability::getStatus, OsUpdateStability::getScore)
                .containsExactly(
                        tuple(CUMULATIVE_IDENTIFIER, List.of(DOTNET_IDENTIFIER), bootedAt,
                                INSTALLED_AT.plus(Duration.ofDays(14)), OsUpdateStabilityStatus.PRELIMINARY, 4.0),
                        tuple(DOTNET_IDENTIFIER, List.of(CUMULATIVE_IDENTIFIER), bootedAt,
                                INSTALLED_AT.plus(Duration.ofDays(14)), OsUpdateStabilityStatus.PRELIMINARY, 4.0));
    }

    @Test
    void applyReport_installedButNotRestartedYet_collectingWithNothingCounted() {
        // setup
        List<DeviceOsAppCrash> appCrashes = new ArrayList<>();
        for (int minutes = 1; minutes <= 10; minutes++) {
            appCrashes.add(new DeviceOsAppCrash(INSTALLED_AT.plus(Duration.ofMinutes(minutes)), "explorer.exe"));
        }
        DeviceOsStabilityReport stabilityReport = DeviceOsStabilityReport.builder()
                .since(LOGS_SINCE)
                .blueScreens(List.of())
                .unexpectedShutdowns(List.of())
                .appCrashesSince(LOGS_SINCE)
                .appCrashes(appCrashes)
                .lastBootAt(INSTALLED_AT.minus(Duration.ofDays(1)))
                .build();
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport);

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofHours(3)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability)
                .extracting(OsUpdateStability::getStatus, OsUpdateStability::getBootedAt,
                        OsUpdateStability::getOnlineHours, OsUpdateStability::getReasons)
                .containsExactly(OsUpdateStabilityStatus.COLLECTING, null, 0, List.of());
        assertThat(stability.getAfterInstall())
                .extracting(OsStabilityFailures::getDays, OsStabilityFailures::getAppCrashes)
                .containsExactly(0.0, 0);
    }

    @Test
    void applyReport_restartAfterTheInstall_failuresCountedFromTheRestart() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.COLLECTING, 0, 0, null);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        Instant bootedAt = INSTALLED_AT.plus(Duration.ofHours(2));
        List<Instant> unexpectedShutdowns = List.of(INSTALLED_AT.minus(Duration.ofHours(1)));
        List<Instant> blueScreens = List.of(bootedAt.plus(Duration.ofHours(1)));
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport(blueScreens, unexpectedShutdowns, bootedAt));

        // execution
        osUpdateStabilityService.applyReport(report, bootedAt.plus(Duration.ofHours(6)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability)
                .extracting(OsUpdateStability::getBootedAt, OsUpdateStability::getStatus,
                        OsUpdateStability::getScore, OsUpdateStability::getOnlineHours)
                .containsExactly(bootedAt, OsUpdateStabilityStatus.PRELIMINARY, 4.0, 1);
        assertThat(stability.getAfterInstall())
                .extracting(OsStabilityFailures::getDays, OsStabilityFailures::getBlueScreens,
                        OsStabilityFailures::getUnexpectedShutdowns)
                .containsExactly(0.25, 1, 0);
    }

    @Test
    void applyReport_blueScreenLoopBeforeTheSeenRestart_countedFromTheFirstBlueScreen() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.COLLECTING, 0, 0, null);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        Instant firstBlueScreenAt = INSTALLED_AT.plus(Duration.ofMinutes(40));
        Instant lastBootAt = INSTALLED_AT.plus(Duration.ofMinutes(60));
        List<Instant> blueScreens = List.of(firstBlueScreenAt, lastBootAt);
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport(blueScreens, List.of(), lastBootAt));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofHours(2)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability.getBootedAt()).isEqualTo(lastBootAt);
        assertThat(stability.getAfterInstall().getBlueScreens()).isEqualTo(2);
    }

    @Test
    void applyReport_laterRestart_bootedAtKept() {
        // setup
        Instant bootedAt = INSTALLED_AT.plus(Duration.ofHours(2));
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.PRELIMINARY, 30, 2,
                INSTALLED_AT.plus(Duration.ofDays(2)));
        stored.setBootedAt(bootedAt);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport(List.of(), List.of(), INSTALLED_AT.plus(Duration.ofDays(2))));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(3)));

        // verifications
        assertThat(savedOne().getBootedAt()).isEqualTo(bootedAt);
    }

    @Test
    void applyReport_windowClosedWithoutARestart_notRated() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.COLLECTING, 0, 0, null);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndStatusIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        DeviceOsReport report = report(List.of(),
                stabilityReport(List.of(), List.of(), INSTALLED_AT.minus(Duration.ofDays(1))));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(15)));

        // verifications
        assertThat(savedOne())
                .extracting(OsUpdateStability::getStatus, OsUpdateStability::getBootedAt,
                        OsUpdateStability::getScore)
                .containsExactly(OsUpdateStabilityStatus.NOT_RATED, null, null);
    }

    @Test
    void applyReport_noLastBootAndBlueScreenHalfAnHourAfterTheInstall_countedFromTheInstallWithFour() {
        // setup
        List<Instant> blueScreens = List.of(INSTALLED_AT.plus(Duration.ofMinutes(30)));
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport(blueScreens, List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(40)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability)
                .extracting(OsUpdateStability::getStatus, OsUpdateStability::getScore, OsUpdateStability::getBootedAt)
                .containsExactly(OsUpdateStabilityStatus.PRELIMINARY, 4.0, null);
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
    void applyReport_systemLogUnreadableOnTheSeventhDay_blueScreenCountedBeforeKept() {
        // setup
        OsUpdateStability stored = storedStabilityWithABlueScreen();
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        DeviceOsStabilityReport systemLogUnreadable = DeviceOsStabilityReport.builder()
                .appCrashesSince(LOGS_SINCE)
                .appCrashes(List.of())
                .build();
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                systemLogUnreadable);

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(7)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability.getAfterInstall().getBlueScreens()).isEqualTo(1);
        assertThat(stability.getScore()).isLessThan(10.0);
        assertThat(stability.getReasons()).extracting(OsUpdateStabilityReason::getType)
                .containsExactly(OsUpdateStabilityReasonType.BLUE_SCREEN);
    }

    @Test
    void applyReport_systemLogClearedAfterTheBlueScreen_blueScreenCountedBeforeKept() {
        // setup
        OsUpdateStability stored = storedStabilityWithABlueScreen();
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        DeviceOsStabilityReport systemLogCleared = DeviceOsStabilityReport.builder()
                .since(INSTALLED_AT.plus(Duration.ofDays(5)))
                .blueScreens(List.of())
                .unexpectedShutdowns(List.of())
                .appCrashesSince(LOGS_SINCE)
                .appCrashes(List.of())
                .build();
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                systemLogCleared);

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(7)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability.getAfterInstall().getBlueScreens()).isEqualTo(1);
        assertThat(stability.getReasons()).extracting(OsUpdateStabilityReason::getType)
                .containsExactly(OsUpdateStabilityReasonType.BLUE_SCREEN);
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
        when(osUpdateStabilityRepository.averageOwnBaselines(TENANT_ID, OS_VERSION, 7.0, 1000))
                .thenReturn(List.of(peers));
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
    void applyReport_twoInstallsWithShortLogs_peersAskedOnce() {
        // setup
        Instant twoDaysBefore = INSTALLED_AT.minus(Duration.ofDays(2));
        DeviceOsStabilityReport stabilityReport = DeviceOsStabilityReport.builder()
                .since(twoDaysBefore)
                .blueScreens(List.of())
                .unexpectedShutdowns(List.of())
                .appCrashesSince(twoDaysBefore)
                .appCrashes(List.of())
                .build();
        Instant dotnetInstalledAt = INSTALLED_AT.plus(Duration.ofMinutes(10));
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT),
                install(DOTNET_IDENTIFIER, DOTNET_TITLE, dotnetInstalledAt)), stabilityReport);

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(15)));

        // verifications
        verify(osUpdateStabilityRepository).averageOwnBaselines(TENANT_ID, OS_VERSION, 7.0, 1000);
        assertThat(saved()).hasSize(2);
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
    void applyReport_uninstallOfTheUpdateFailed_notRolledBack() {
        // setup
        DeviceOsUpdateHistoryEntry failedUninstall = historyEntry(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE,
                INSTALLED_AT.plus(Duration.ofMinutes(20)), OsUpdateOperation.UNINSTALL);
        failedUninstall.setResult(OsUpdateInstallResult.FAILED);
        List<DeviceOsUpdateHistoryEntry> history =
                List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT), failedUninstall);
        DeviceOsReport report = report(history, stabilityReport(List.of(), List.of()));

        // execution
        osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(30)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability.getScore()).isNull();
        assertThat(stability.getReasons()).isEmpty();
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
    void applyReport_firstRatedBelowSeven_returnedAndMarkedAsTold() {
        // setup
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT),
                historyEntry(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT.plus(Duration.ofMinutes(20)),
                        OsUpdateOperation.UNINSTALL));
        DeviceOsReport report = report(history, stabilityReport(List.of(), List.of()));
        Instant receivedAt = INSTALLED_AT.plus(Duration.ofMinutes(30));

        // execution
        List<OsUpdateStability> newlyUnstable = osUpdateStabilityService.applyReport(report, receivedAt);

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(newlyUnstable).containsExactly(stability);
        assertThat(stability.getUnstableNotifiedAt()).isEqualTo(receivedAt);
    }

    @Test
    void applyReport_batchRatedBelowSevenAtOnce_allReturnedTogetherAndMarked() {
        // setup
        Instant dotnetAt = INSTALLED_AT.plus(Duration.ofMinutes(5));
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT),
                install(DOTNET_IDENTIFIER, DOTNET_TITLE, dotnetAt),
                historyEntry(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT.plus(Duration.ofMinutes(20)),
                        OsUpdateOperation.UNINSTALL),
                historyEntry(DOTNET_IDENTIFIER, DOTNET_TITLE, INSTALLED_AT.plus(Duration.ofMinutes(21)),
                        OsUpdateOperation.UNINSTALL));
        DeviceOsReport report = report(history, stabilityReport(List.of(), List.of()));
        Instant receivedAt = INSTALLED_AT.plus(Duration.ofMinutes(30));

        // execution
        List<OsUpdateStability> newlyUnstable = osUpdateStabilityService.applyReport(report, receivedAt);

        // verifications
        assertThat(newlyUnstable)
                .extracting(OsUpdateStability::getIdentifier, OsUpdateStability::getUnstableNotifiedAt)
                .containsExactlyInAnyOrder(tuple(CUMULATIVE_IDENTIFIER, receivedAt),
                        tuple(DOTNET_IDENTIFIER, receivedAt));
    }

    @Test
    void applyReport_deviceStillUnstableFromAToldInstall_nothingReturnedButTheNewOneMarked() {
        // setup
        OsUpdateStability told = toldStability(3.0);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndUnstableNotifiedAtIsNotNullAndInstalledAtAfter(
                TENANT_ID, MACHINE_ID, INSTALLED_AT.minus(Duration.ofDays(14)))).thenReturn(List.of(told));
        Instant receivedAt = INSTALLED_AT.plus(Duration.ofMinutes(30));

        // execution
        List<OsUpdateStability> newlyUnstable = osUpdateStabilityService.applyReport(rolledBackReport(), receivedAt);

        // verifications
        assertThat(newlyUnstable).isEmpty();
        assertThat(savedOne().getUnstableNotifiedAt()).isEqualTo(receivedAt);
    }

    @Test
    void applyReport_toldInstallScoredBackUp_deviceStableAgainAndTheNewOneReturned() {
        // setup
        OsUpdateStability told = toldStability(8.0);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndUnstableNotifiedAtIsNotNullAndInstalledAtAfter(
                TENANT_ID, MACHINE_ID, INSTALLED_AT.minus(Duration.ofDays(14)))).thenReturn(List.of(told));
        Instant receivedAt = INSTALLED_AT.plus(Duration.ofMinutes(30));

        // execution
        List<OsUpdateStability> newlyUnstable = osUpdateStabilityService.applyReport(rolledBackReport(), receivedAt);

        // verifications
        assertThat(newlyUnstable).containsExactly(savedOne());
        assertThat(newlyUnstable.getFirst().getUnstableNotifiedAt()).isEqualTo(receivedAt);
    }

    @Test
    void applyReport_belowSevenAndAlreadyTold_notReturnedAgain() {
        // setup
        OsUpdateStability stored = storedStabilityWithABlueScreen();
        Instant toldAt = INSTALLED_AT.plus(Duration.ofDays(2));
        stored.setUnstableNotifiedAt(toldAt);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT),
                historyEntry(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT.plus(Duration.ofDays(5)),
                        OsUpdateOperation.UNINSTALL));
        DeviceOsReport report = report(history, stabilityReport(List.of(), List.of()));

        // execution
        List<OsUpdateStability> newlyUnstable =
                osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(6)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability.getScore()).isLessThan(7.0);
        assertThat(newlyUnstable).isEmpty();
        assertThat(stability.getUnstableNotifiedAt()).isEqualTo(toldAt);
    }

    @Test
    void applyReport_ratedSevenOrMore_nothingToTell() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.PRELIMINARY, 150, 6,
                INSTALLED_AT.plus(Duration.ofDays(6)));
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        DeviceOsReport report = report(List.of(install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT)),
                stabilityReport(List.of(), List.of()));

        // execution
        List<OsUpdateStability> newlyUnstable =
                osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofDays(6)));

        // verifications
        OsUpdateStability stability = savedOne();
        assertThat(stability.getScore()).isEqualTo(10.0);
        assertThat(newlyUnstable).isEmpty();
        assertThat(stability.getUnstableNotifiedAt()).isNull();
    }

    @Test
    void applyReport_manyAppCrashesAfterTheInstall_penaltyCappedAtTwo() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.PRELIMINARY, 30, 2,
                INSTALLED_AT.plus(Duration.ofDays(2)));
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        List<DeviceOsAppCrash> appCrashes = new ArrayList<>();
        for (int minutes = 1; minutes <= 15; minutes++) {
            appCrashes.add(new DeviceOsAppCrash(INSTALLED_AT.plus(Duration.ofMinutes(minutes)), "outlook.exe"));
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
    void applyReport_appCrashesOfSeveralPrograms_theThreeThatCrashedMostAfterTheInstall() {
        // setup
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.PRELIMINARY, 30, 2,
                INSTALLED_AT.plus(Duration.ofDays(2)));
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndInstalledAtIn(
                eq(TENANT_ID), eq(MACHINE_ID), anyCollection())).thenReturn(List.of(stored));
        List<DeviceOsAppCrash> appCrashes = new ArrayList<>();
        addCrashes(appCrashes, "acrobat.exe", INSTALLED_AT.minus(Duration.ofDays(1)), 5);
        addCrashes(appCrashes, "explorer.exe", INSTALLED_AT, 3);
        addCrashes(appCrashes, "teams.exe", INSTALLED_AT, 2);
        addCrashes(appCrashes, "outlook.exe", INSTALLED_AT, 2);
        addCrashes(appCrashes, "zoom.exe", INSTALLED_AT, 1);
        addCrashes(appCrashes, null, INSTALLED_AT, 4);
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
        assertThat(savedOne().getReasons())
                .extracting(OsUpdateStabilityReason::getType, OsUpdateStabilityReason::getAfterInstall,
                        OsUpdateStabilityReason::getPrograms)
                .containsExactly(tuple(OsUpdateStabilityReasonType.APP_CRASHES, 12,
                        List.of("explorer.exe", "outlook.exe", "teams.exe")));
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
                .appCrashes(List.of(new DeviceOsAppCrash(INSTALLED_AT.plusSeconds(60), "outlook.exe"),
                        new DeviceOsAppCrash(INSTALLED_AT.plusSeconds(120), "outlook.exe")))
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
        List<OsUpdateStability> newlyUnstable =
                osUpdateStabilityService.applyReport(report, INSTALLED_AT.plus(Duration.ofMinutes(5)));

        // verifications
        verifyNoInteractions(osUpdateStabilityRepository);
        assertThat(newlyUnstable).isEmpty();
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
        return stabilityReport(blueScreens, unexpectedShutdowns, null);
    }

    private static DeviceOsStabilityReport stabilityReport(List<Instant> blueScreens, List<Instant> unexpectedShutdowns,
                                                           Instant lastBootAt) {
        return DeviceOsStabilityReport.builder()
                .windowsIndex(8.1)
                .since(LOGS_SINCE)
                .blueScreens(blueScreens)
                .unexpectedShutdowns(unexpectedShutdowns)
                .appCrashesSince(LOGS_SINCE)
                .appCrashes(List.of())
                .lastBootAt(lastBootAt)
                .build();
    }

    // One crash a minute from a minute after `from`.
    private static void addCrashes(List<DeviceOsAppCrash> appCrashes, String program, Instant from, int count) {
        for (int minutes = 1; minutes <= count; minutes++) {
            Instant at = from.plus(Duration.ofMinutes(minutes));
            appCrashes.add(new DeviceOsAppCrash(at, program));
        }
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
                .identifier(CUMULATIVE_IDENTIFIER)
                .installedTogether(List.of())
                .installedAt(INSTALLED_AT)
                .baseline(baseline)
                .status(status)
                .onlineHours(onlineHours)
                .onlineDays(onlineDays)
                .lastReportAt(lastReportAt)
                .reasons(List.of())
                .build();
    }

    private static OsUpdateStability storedStabilityWithABlueScreen() {
        OsUpdateStability stored = storedStability(OsUpdateStabilityStatus.PRELIMINARY, 120, 6,
                INSTALLED_AT.plus(Duration.ofDays(6)));
        stored.setAfterInstall(OsStabilityFailures.builder()
                .to(INSTALLED_AT.plus(Duration.ofDays(6)))
                .days(6)
                .blueScreens(1)
                .unexpectedShutdowns(0)
                .appCrashes(0)
                .firstDayBlueScreens(0)
                .firstDayUnexpectedShutdowns(0)
                .build());
        return stored;
    }

    // An install of an earlier update a week before, told as unstable, scoring `score` now.
    private static OsUpdateStability toldStability(double score) {
        return OsUpdateStability.builder()
                .id("told-1")
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .identifier("earlier:1")
                .installedAt(INSTALLED_AT.minus(Duration.ofDays(7)))
                .status(OsUpdateStabilityStatus.FINAL)
                .score(score)
                .unstableNotifiedAt(INSTALLED_AT.minus(Duration.ofDays(6)))
                .build();
    }

    // The cumulative update installed and uninstalled 20 minutes later: rated 2 at once.
    private DeviceOsReport rolledBackReport() {
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT),
                historyEntry(CUMULATIVE_IDENTIFIER, CUMULATIVE_TITLE, INSTALLED_AT.plus(Duration.ofMinutes(20)),
                        OsUpdateOperation.UNINSTALL));
        return report(history, stabilityReport(List.of(), List.of()));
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
