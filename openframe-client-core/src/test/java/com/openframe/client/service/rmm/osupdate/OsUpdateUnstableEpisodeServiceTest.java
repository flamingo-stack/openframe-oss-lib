package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.config.OsUpdateStabilityProperties;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.repository.rmm.osupdate.OsUpdateStabilityRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateUnstableEpisodeServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final Instant INSTALLED_AT = Instant.parse("2026-12-01T03:00:00Z");
    private static final Instant TOLD_SINCE = INSTALLED_AT.minus(Duration.ofDays(14));
    private static final Instant AT = INSTALLED_AT.plus(Duration.ofHours(30));

    @Mock private OsUpdateStabilityRepository osUpdateStabilityRepository;

    private OsUpdateUnstableEpisodeService osUpdateUnstableEpisodeService;

    @BeforeEach
    void setUp() {
        osUpdateUnstableEpisodeService =
                new OsUpdateUnstableEpisodeService(osUpdateStabilityRepository, new OsUpdateStabilityProperties());
    }

    @Test
    void markUnstable_firstRatedBelowSevenOnAStableDevice_returnedAndSavedAsTold() {
        // setup
        OsUpdateStability unstable = rated("cu-1", INSTALLED_AT, 2.0);

        // execution
        List<OsUpdateStability> batch = osUpdateUnstableEpisodeService.markUnstable(List.of(unstable), AT);

        // verifications
        assertThat(batch).containsExactly(unstable);
        assertThat(unstable.getUnstableNotifiedAt()).isEqualTo(AT);
        verify(osUpdateStabilityRepository).saveAll(List.of(unstable));
    }

    @Test
    void markUnstable_batchRatedBelowSevenAtOnce_oneBatchOldestInstallFirst() {
        // setup
        OsUpdateStability later = rated("net-1", INSTALLED_AT.plus(Duration.ofMinutes(5)), 2.0);
        OsUpdateStability first = rated("cu-1", INSTALLED_AT, 2.0);

        // execution
        List<OsUpdateStability> batch = osUpdateUnstableEpisodeService.markUnstable(List.of(later, first), AT);

        // verifications
        assertThat(batch).containsExactly(first, later);
        assertThat(batch).allSatisfy(stability -> assertThat(stability.getUnstableNotifiedAt()).isEqualTo(AT));
    }

    @Test
    void markUnstable_ratedSevenOrMore_nothingMarkedNorAsked() {
        // setup
        OsUpdateStability stable = rated("cu-1", INSTALLED_AT, 7.0);

        // execution
        List<OsUpdateStability> batch = osUpdateUnstableEpisodeService.markUnstable(List.of(stable), AT);

        // verifications
        assertThat(batch).isEmpty();
        assertThat(stable.getUnstableNotifiedAt()).isNull();
        verifyNoInteractions(osUpdateStabilityRepository);
    }

    @Test
    void markUnstable_notRatedYet_nothingToTell() {
        // setup
        OsUpdateStability collecting = rated("cu-1", INSTALLED_AT, null);

        // execution
        List<OsUpdateStability> batch = osUpdateUnstableEpisodeService.markUnstable(List.of(collecting), AT);

        // verifications
        assertThat(batch).isEmpty();
        verifyNoInteractions(osUpdateStabilityRepository);
    }

    @Test
    void markUnstable_belowSevenAndAlreadyTold_notToldAgain() {
        // setup
        Instant toldAt = AT.minus(Duration.ofDays(1));
        OsUpdateStability told = rated("cu-1", INSTALLED_AT, 2.0);
        told.setUnstableNotifiedAt(toldAt);

        // execution
        List<OsUpdateStability> batch = osUpdateUnstableEpisodeService.markUnstable(List.of(told), AT);

        // verifications
        assertThat(batch).isEmpty();
        assertThat(told.getUnstableNotifiedAt()).isEqualTo(toldAt);
        verifyNoInteractions(osUpdateStabilityRepository);
    }

    @Test
    void markUnstable_deviceStillUnstableFromAToldInstall_nothingToldButTheNewOneMarked() {
        // setup
        OsUpdateStability earlier = told("earlier-1", 3.0);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndUnstableNotifiedAtIsNotNullAndInstalledAtAfter(
                TENANT_ID, MACHINE_ID, TOLD_SINCE)).thenReturn(List.of(earlier));
        OsUpdateStability unstable = rated("cu-1", INSTALLED_AT, 2.0);

        // execution
        List<OsUpdateStability> batch = osUpdateUnstableEpisodeService.markUnstable(List.of(unstable), AT);

        // verifications
        assertThat(batch).isEmpty();
        assertThat(unstable.getUnstableNotifiedAt()).isEqualTo(AT);
        verify(osUpdateStabilityRepository).saveAll(List.of(unstable));
    }

    @Test
    void markUnstable_toldInstallScoredBackUp_deviceStableAgainAndTheNewOneTold() {
        // setup
        OsUpdateStability earlier = told("earlier-1", 8.0);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndUnstableNotifiedAtIsNotNullAndInstalledAtAfter(
                TENANT_ID, MACHINE_ID, TOLD_SINCE)).thenReturn(List.of(earlier));
        OsUpdateStability unstable = rated("cu-1", INSTALLED_AT, 2.0);

        // execution
        List<OsUpdateStability> batch = osUpdateUnstableEpisodeService.markUnstable(List.of(unstable), AT);

        // verifications
        assertThat(batch).containsExactly(unstable);
    }

    @Test
    void markUnstable_toldInstallRatedBackUpByThisReport_itsNewScoreCounts() {
        // setup
        OsUpdateStability storedEarlier = told("earlier-1", 3.0);
        when(osUpdateStabilityRepository.findByTenantIdAndMachineIdAndUnstableNotifiedAtIsNotNullAndInstalledAtAfter(
                TENANT_ID, MACHINE_ID, TOLD_SINCE)).thenReturn(List.of(storedEarlier));
        OsUpdateStability ratedEarlier = told("earlier-1", 7.5);
        OsUpdateStability unstable = rated("cu-1", INSTALLED_AT, 2.0);

        // execution
        List<OsUpdateStability> batch =
                osUpdateUnstableEpisodeService.markUnstable(List.of(ratedEarlier, unstable), AT);

        // verifications
        assertThat(batch).containsExactly(unstable);
    }

    private static OsUpdateStability rated(String identifier, Instant installedAt, Double score) {
        return OsUpdateStability.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .identifier(identifier)
                .installedAt(installedAt)
                .score(score)
                .build();
    }

    // An install of an earlier update a week before, told as unstable, scoring `score`.
    private static OsUpdateStability told(String id, double score) {
        OsUpdateStability told = rated("earlier:1", INSTALLED_AT.minus(Duration.ofDays(7)), score);
        told.setId(id);
        told.setUnstableNotifiedAt(INSTALLED_AT.minus(Duration.ofDays(6)));
        return told;
    }
}
