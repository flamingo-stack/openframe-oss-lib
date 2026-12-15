package com.openframe.management.service;

import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings.Resync;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolApiKey;
import com.openframe.data.document.tool.ToolCredentials;
import com.openframe.data.document.tool.ToolUrl;
import com.openframe.data.document.tool.ToolUrlType;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.WindowsDiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.FleetMdmClient.DiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WindowsDiskEncryptionResyncServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String FLEET_API_URL = "http://fleet-service.platform.svc.cluster.local";
    private static final long MAX_LIFT = 25L;
    private static final Duration FULL_RESYNC_AFTER = Duration.ofHours(24);
    private static final List<String> ORGANIZATIONS = List.of("org-1", "org-2");

    @Mock private WindowsDiskEncryptionSettingsRepository settingsRepository;
    @Mock private WindowsDiskEncryptionHosts windowsDiskEncryptionHosts;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private FleetMdmClient fleet;

    private final List<String[]> clientsBuilt = new ArrayList<>();
    private final List<SavedState> saves = new ArrayList<>();
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private WindowsDiskEncryptionResyncService service;

    @BeforeEach
    void setUp() {
        service = new WindowsDiskEncryptionResyncService(settingsRepository, windowsDiskEncryptionHosts,
                tenantIdProvider, meterRegistry, MAX_LIFT, FULL_RESYNC_AFTER) {
            @Override
            FleetMdmClient newClient(String apiUrl, String apiToken, String tenantId) {
                clientsBuilt.add(new String[]{apiUrl, apiToken, tenantId});
                return fleet;
            }
        };
        lenient().when(tenantIdProvider.isTenantRegistered()).thenReturn(true);
        lenient().when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
    }

    @Test
    void resyncIfNeeded_neverApplied_sendsTheFullSetWithTheNextGenerationAndMaxLiftThenMarksItApplied() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings(4L)));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L, 9L));
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(7L, 9L), 5L, MAX_LIFT)).thenReturn(new DiskEncryptionHosts(2, 1, 0));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(7L, 9L), 5L, MAX_LIFT);
        assertThat(clientsBuilt).containsExactly(new String[]{FLEET_API_URL + ":8080", "token-1", TENANT_ID});
        assertThat(saves).hasSize(2);
        assertThat(saves.get(0).generation()).isEqualTo(5L);
        assertThat(saves.get(0).appliedHostIdsDigest()).isNull();
        SavedState applied = saves.get(1);
        assertThat(applied.generation()).isEqualTo(5L);
        assertThat(applied.appliedGeneration()).isEqualTo(5L);
        assertThat(applied.appliedHostIdsDigest()).isEqualTo(WindowsDiskEncryptionResyncService.digestOf(List.of(7L, 9L)));
        assertThat(applied.appliedAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        assertThat(resyncs("applied")).isEqualTo(1.0);
    }

    @Test
    void resyncIfNeeded_sameSetAppliedRecently_callsNothing() {
        // setup
        WindowsDiskEncryptionSettings settings = applied(settings(5L), List.of(7L, 9L), 5L, Instant.now().minusSeconds(60));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L, 9L));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verify(settingsRepository, never()).save(any());
        assertThat(clientsBuilt).isEmpty();
        verifyNoInteractions(fleet);
    }

    @Test
    void resyncIfNeeded_sameSetAppliedLongerAgoThanTheFullResync_sendsItAgain() {
        // setup
        Instant longAgo = Instant.now().minus(FULL_RESYNC_AFTER).minusSeconds(1);
        when(settingsRepository.findFirstBy())
                .thenReturn(Optional.of(applied(settings(5L), List.of(7L, 9L), 5L, longAgo)));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L, 9L));
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(7L, 9L), 6L, MAX_LIFT)).thenReturn(new DiskEncryptionHosts(2, 0, 0));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(7L, 9L), 6L, MAX_LIFT);
        assertThat(saves.getLast().appliedGeneration()).isEqualTo(6L);
    }

    @Test
    void resyncIfNeeded_pcMovedIntoARequiredOrganization_sendsTheNewSet() {
        // setup
        when(settingsRepository.findFirstBy())
                .thenReturn(Optional.of(applied(settings(5L), List.of(7L, 9L), 5L, Instant.now())));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L, 9L, 12L));
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(7L, 9L, 12L), 6L, MAX_LIFT))
                .thenReturn(new DiskEncryptionHosts(3, 1, 0));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(7L, 9L, 12L), 6L, MAX_LIFT);
        assertThat(saves.getLast().appliedHostIdsDigest())
                .isEqualTo(WindowsDiskEncryptionResyncService.digestOf(List.of(7L, 9L, 12L)));
    }

    @Test
    void resyncIfNeeded_savedByAUserSinceTheLastResync_sendsTheSetOnce() {
        // setup
        when(settingsRepository.findFirstBy())
                .thenReturn(Optional.of(applied(settings(6L), List.of(7L, 9L), 5L, Instant.now())));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L, 9L));
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(7L, 9L), 7L, MAX_LIFT)).thenReturn(new DiskEncryptionHosts(2, 0, 0));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(7L, 9L), 7L, MAX_LIFT);
    }

    @Test
    void resyncIfNeeded_neverSaved_callsNothing() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verifyNoInteractions(windowsDiskEncryptionHosts, fleet);
        assertThat(clientsBuilt).isEmpty();
    }

    @Test
    void resyncIfNeeded_noApiToken_readsNothing() {
        // execution
        service.resyncIfNeeded(fleetTool(null));

        // verifications
        verifyNoInteractions(settingsRepository, windowsDiskEncryptionHosts, fleet);
    }

    @Test
    void resyncIfNeeded_tenantNotRegistered_readsNothing() {
        // setup
        when(tenantIdProvider.isTenantRegistered()).thenReturn(false);

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verifyNoInteractions(settingsRepository, windowsDiskEncryptionHosts, fleet);
    }

    @Test
    void resyncIfNeeded_settingsSavedMeanwhile_callsNoFleet() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings(4L)));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L));
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenThrow(new OptimisticLockingFailureException("version changed"));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verifyNoInteractions(fleet);
        assertThat(clientsBuilt).isEmpty();
    }

    @Test
    void resyncIfNeeded_fleetAppliedANewerGeneration_notMarkedApplied() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings(4L)));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L));
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(7L), 5L, MAX_LIFT))
                .thenThrow(new FleetMdmApiException("stale", 409, "{}", "Windows disk encryption generation is stale"));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        assertThat(saves).hasSize(1);
        assertThat(saves.getFirst().appliedHostIdsDigest()).isNull();
        assertThat(resyncs("stale")).isEqualTo(1.0);
    }

    @Test
    void resyncIfNeeded_wouldLiftMoreThanMaxLift_marksTheSetRefusedNotApplied() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings(4L)));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of());
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(), 5L, MAX_LIFT))
                .thenThrow(new FleetMdmApiException("too many", 422, "{}", "would lift 40 hosts, more than 25"));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        assertThat(saves).hasSize(2);
        SavedState refused = saves.getLast();
        assertThat(refused.appliedGeneration()).isZero();
        assertThat(refused.refusedGeneration()).isEqualTo(5L);
        assertThat(refused.refusedHostIdsDigest()).isEqualTo(WindowsDiskEncryptionResyncService.digestOf(List.of()));
        assertThat(resyncs("refused")).isEqualTo(1.0);
    }

    @Test
    void resyncIfNeeded_sameSetRefusedRecently_callsNothing() {
        // setup
        WindowsDiskEncryptionSettings settings = refused(settings(5L), List.of(7L), 5L, Instant.now().minusSeconds(60));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verify(settingsRepository, never()).save(any());
        verifyNoInteractions(fleet);
    }

    @Test
    void resyncIfNeeded_refusedSetChangedSince_sendsTheNewSet() {
        // setup
        when(settingsRepository.findFirstBy())
                .thenReturn(Optional.of(refused(settings(5L), List.of(7L), 5L, Instant.now())));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L, 9L));
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(7L, 9L), 6L, MAX_LIFT)).thenReturn(new DiskEncryptionHosts(2, 1, 0));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(7L, 9L), 6L, MAX_LIFT);
        assertThat(saves.getLast().appliedGeneration()).isEqualTo(6L);
    }

    @Test
    void resyncIfNeeded_sameSetRefusedLongerAgoThanTheFullResync_sendsItAgain() {
        // setup
        Instant longAgo = Instant.now().minus(FULL_RESYNC_AFTER).minusSeconds(1);
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(refused(settings(5L), List.of(7L), 5L, longAgo)));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L));
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(7L), 6L, MAX_LIFT)).thenReturn(new DiskEncryptionHosts(1, 0, 0));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(7L), 6L, MAX_LIFT);
    }

    @Test
    void resyncIfNeeded_fleetFails_passesTheFailureOnWithoutMarkingApplied() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings(4L)));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L));
        givenSaves();
        FleetMdmApiException failure = new FleetMdmApiException("down", 503, "{}");
        when(fleet.replaceHostDiskEncryption(List.of(7L), 5L, MAX_LIFT)).thenThrow(failure);

        // execution / verifications
        assertThatThrownBy(() -> service.resyncIfNeeded(fleetTool("token-1"))).isSameAs(failure);
        assertThat(saves).hasSize(1);
    }

    @Test
    void resyncIfNeeded_appliedStateNotStoredBecauseOfAConcurrentSave_stillReturnsQuietly() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings(4L)));
        when(windowsDiskEncryptionHosts.fleetHostIds(ORGANIZATIONS)).thenReturn(List.of(7L));
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenAnswer(call -> record(call.getArgument(0)))
                .thenThrow(new OptimisticLockingFailureException("version changed"));
        when(fleet.replaceHostDiskEncryption(List.of(7L), 5L, MAX_LIFT)).thenReturn(new DiskEncryptionHosts(1, 1, 0));

        // execution
        service.resyncIfNeeded(fleetTool("token-1"));

        // verifications
        verify(fleet).replaceHostDiskEncryption(anyList(), anyLong(), anyLong());
        assertThat(saves).hasSize(1);
    }

    @Test
    void newClient_buildsARealFleetClient() {
        // setup
        WindowsDiskEncryptionResyncService real = new WindowsDiskEncryptionResyncService(settingsRepository,
                windowsDiskEncryptionHosts, tenantIdProvider, meterRegistry, MAX_LIFT, FULL_RESYNC_AFTER);

        // execution / verifications
        assertThat(real.newClient(FLEET_API_URL, "token-1", TENANT_ID)).isNotNull().isNotSameAs(fleet);
    }

    @Test
    void digestOf_differentSets_differentDigests() {
        // execution / verifications
        assertThat(WindowsDiskEncryptionResyncService.digestOf(List.of(7L, 9L)))
                .isEqualTo(WindowsDiskEncryptionResyncService.digestOf(List.of(7L, 9L)))
                .isNotEqualTo(WindowsDiskEncryptionResyncService.digestOf(List.of(79L)))
                .isNotEqualTo(WindowsDiskEncryptionResyncService.digestOf(List.of()))
                .hasSize(64);
    }

    private void givenSaves() {
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenAnswer(call -> record(call.getArgument(0)));
    }

    private WindowsDiskEncryptionSettings record(WindowsDiskEncryptionSettings settings) {
        Resync applied = Optional.ofNullable(settings.getAppliedResync()).orElseGet(Resync::new);
        Resync refused = Optional.ofNullable(settings.getRefusedResync()).orElseGet(Resync::new);
        saves.add(new SavedState(settings.getGeneration(), applied.getHostIdsDigest(), applied.getGeneration(),
                applied.getAt(), refused.getHostIdsDigest(), refused.getGeneration()));
        return settings;
    }

    private double resyncs(String result) {
        return meterRegistry.counter("openframe.fleet_mdm.disk_encryption.resync", "result", result).count();
    }

    private record SavedState(long generation, String appliedHostIdsDigest, long appliedGeneration, Instant appliedAt,
                              String refusedHostIdsDigest, long refusedGeneration) {
    }

    private static WindowsDiskEncryptionSettings settings(long generation) {
        return WindowsDiskEncryptionSettings.builder()
                .tenantId(TENANT_ID)
                .organizationIds(new ArrayList<>(ORGANIZATIONS))
                .generation(generation)
                .build();
    }

    private static WindowsDiskEncryptionSettings applied(WindowsDiskEncryptionSettings settings, List<Long> hostIds,
                                                        long appliedGeneration, Instant appliedAt) {
        settings.setAppliedResync(new Resync(WindowsDiskEncryptionResyncService.digestOf(hostIds),
                appliedGeneration, appliedAt));
        return settings;
    }

    private static WindowsDiskEncryptionSettings refused(WindowsDiskEncryptionSettings settings, List<Long> hostIds,
                                                        long refusedGeneration, Instant refusedAt) {
        settings.setRefusedResync(new Resync(WindowsDiskEncryptionResyncService.digestOf(hostIds),
                refusedGeneration, refusedAt));
        return settings;
    }

    private static IntegratedTool fleetTool(String token) {
        ToolCredentials credentials = new ToolCredentials();
        if (token != null) {
            ToolApiKey apiKey = new ToolApiKey();
            apiKey.setKey(token);
            credentials.setApiKey(apiKey);
        }
        IntegratedTool tool = new IntegratedTool();
        tool.setToolUrls(List.of(ToolUrl.builder().url(FLEET_API_URL).port("8080").type(ToolUrlType.API).build()));
        tool.setCredentials(credentials);
        return tool;
    }
}
