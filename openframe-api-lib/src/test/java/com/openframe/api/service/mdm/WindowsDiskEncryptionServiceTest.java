package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.DiskEncryptionOrganization;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.organization.OrganizationStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WindowsDiskEncryptionServiceTest {

    private static final String USER_ID = "user-1";
    private static final String NORTHWIND = "org-northwind";
    private static final String HARBOR = "org-harbor";
    private static final String ACME = "org-acme";

    @Mock private WindowsDiskEncryptionSettingsRepository settingsRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private MachineRepository machineRepository;
    @Mock private FleetHostIdResolver fleetHostIdResolver;
    @Mock private FleetMdmClientProvider fleetMdmClientProvider;
    @Mock private FleetMdmClient fleet;
    @Mock private TenantIdProvider tenantIdProvider;

    private final List<SavedState> saves = new ArrayList<>();

    @InjectMocks
    private WindowsDiskEncryptionService service;

    @Test
    void updateWindowsDiskEncryption_firstSave_requiresTheHostsOfTheOrganizationsAndSaves() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        givenWindowsMachines(Set.of(NORTHWIND, HARBOR), Map.of("m-1", NORTHWIND, "m-2", HARBOR, "m-3", NORTHWIND));
        when(fleetHostIdResolver.resolveAll(argThat((Collection<String> ids) -> Set.copyOf(ids).equals(Set.of("m-1", "m-2", "m-3")))))
                .thenReturn(Map.of("m-1", 9L, "m-2", 7L));
        givenFleet();
        when(fleet.requireHostDiskEncryption(List.of(7L, 9L))).thenReturn(2L);
        givenSaveReturnsItsArgument();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(NORTHWIND, HARBOR), USER_ID);

        // verifications
        verify(fleet, never()).liftHostDiskEncryption(anyList());
        assertThat(saves).hasSize(2);
        SavedState beforeFleet = saves.get(0);
        assertThat(beforeFleet.tenantId()).isEqualTo("tenant-1");
        assertThat(beforeFleet.organizationIds()).isEmpty();
        assertThat(beforeFleet.hostIdsSentToFleet()).containsExactly(7L, 9L);
        assertThat(beforeFleet.savingUntil()).isCloseTo(Instant.now().plus(WindowsDiskEncryptionService.SAVE_LEASE),
                within(1, ChronoUnit.MINUTES));
        SavedState afterFleet = saves.get(1);
        assertThat(afterFleet.savingUntil()).isNull();
        assertThat(afterFleet.organizationIds()).containsExactly(NORTHWIND, HARBOR);
        assertThat(afterFleet.hostIdsSentToFleet()).containsExactly(7L, 9L);
        assertThat(afterFleet.updatedBy()).isEqualTo(USER_ID);
        assertThat(afterFleet.updatedAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        assertThat(result.getOrganizationIds()).containsExactly(NORTHWIND, HARBOR);
    }

    @Test
    void updateWindowsDiskEncryption_organizationTakenOut_liftsItsHostsAndKeepsTheOthers() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(sentToFleet(settings(NORTHWIND, HARBOR), 9L, 7L)));
        givenWindowsMachines(Set.of(NORTHWIND), Map.of("m-1", NORTHWIND));
        when(fleetHostIdResolver.resolveAll(List.of("m-1"))).thenReturn(Map.of("m-1", 9L));
        givenFleet();
        when(fleet.requireHostDiskEncryption(List.of(9L))).thenReturn(1L);
        when(fleet.liftHostDiskEncryption(List.of(7L))).thenReturn(1L);
        givenSaveReturnsItsArgument();

        // execution
        service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        verify(fleet).liftHostDiskEncryption(List.of(7L));
        assertThat(saves.get(0).hostIdsSentToFleet()).containsExactly(9L, 7L);
        assertThat(saves.get(1).organizationIds()).containsExactly(NORTHWIND);
        assertThat(saves.get(1).hostIdsSentToFleet()).containsExactly(9L);
    }

    @Test
    void updateWindowsDiskEncryption_noOrganizations_liftsEveryHostItRequired() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(sentToFleet(settings(HARBOR), 7L)));
        givenFleet();
        when(fleet.liftHostDiskEncryption(List.of(7L))).thenReturn(1L);
        givenSaveReturnsItsArgument();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(), USER_ID);

        // verifications
        verify(fleet, never()).requireHostDiskEncryption(anyList());
        verifyNoInteractions(machineRepository);
        assertThat(result.getOrganizationIds()).isEmpty();
        assertThat(saves.get(1).hostIdsSentToFleet()).isEmpty();
    }

    @Test
    void updateWindowsDiskEncryption_organizationWithoutWindowsHosts_savesWithoutCallingFleet() {
        // setup
        givenOrganizations(organization(ACME, "Acme"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        givenWindowsMachines(Set.of(ACME), Map.of());
        when(fleetHostIdResolver.resolveAll(List.of())).thenReturn(Map.of());
        givenFleet();
        givenSaveReturnsItsArgument();

        // execution
        service.updateWindowsDiskEncryption(List.of(ACME), USER_ID);

        // verifications
        verifyNoInteractions(fleet);
        assertThat(saves).hasSize(2);
        assertThat(saves.get(1).organizationIds()).containsExactly(ACME);
    }

    @Test
    void updateWindowsDiskEncryption_manyHosts_sendsThemInBatches() {
        // setup
        int hosts = WindowsDiskEncryptionService.FLEET_BATCH_SIZE + 1;
        Map<String, String> machines = LongStream.rangeClosed(1, hosts).boxed()
                .collect(Collectors.toMap(id -> "m-" + id, id -> NORTHWIND));
        Map<String, Long> hostIds = LongStream.rangeClosed(1, hosts).boxed()
                .collect(Collectors.toMap(id -> "m-" + id, id -> id));
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        givenWindowsMachines(Set.of(NORTHWIND), machines);
        when(fleetHostIdResolver.resolveAll(anyList())).thenReturn(hostIds);
        givenFleet();
        when(fleet.requireHostDiskEncryption(anyList())).thenAnswer(call -> (long) call.<List<Long>>getArgument(0).size());
        givenSaveReturnsItsArgument();

        // execution
        service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        verify(fleet).requireHostDiskEncryption(LongStream.rangeClosed(1, WindowsDiskEncryptionService.FLEET_BATCH_SIZE)
                .boxed().toList());
        verify(fleet).requireHostDiskEncryption(List.of((long) hosts));
    }

    @Test
    void updateWindowsDiskEncryption_unknownOrganization_refusedWithoutCallingFleetOrSaving() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(NORTHWIND, "org-unknown"), USER_ID))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("org-unknown");
        verifyNoInteractions(fleetMdmClientProvider);
        verify(settingsRepository, never()).save(any());
    }

    @Test
    void updateWindowsDiskEncryption_deletedOrganization_refusedWithoutCallingFleetOrSaving() {
        // setup
        Organization deleted = organization(HARBOR, "Harbor Logistics");
        deleted.setStatus(OrganizationStatus.DELETED);
        givenOrganizations(deleted);

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(HARBOR), USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(fleetMdmClientProvider);
        verify(settingsRepository, never()).save(any());
    }

    @Test
    void updateWindowsDiskEncryption_blankOrganizationId_refusedWithoutReading() {
        // setup
        List<String> ids = new ArrayList<>();
        ids.add(" ");

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(ids, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(organizationRepository, fleetMdmClientProvider);
    }

    @Test
    void updateWindowsDiskEncryption_fleetRefuses_keepsTheShownOrganizationsAndWhatWasSent() {
        // setup
        givenOrganizations(organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(sentToFleet(settings(NORTHWIND), 5L)));
        givenWindowsMachines(Set.of(HARBOR), Map.of("m-1", HARBOR));
        when(fleetHostIdResolver.resolveAll(List.of("m-1"))).thenReturn(Map.of("m-1", 9L));
        givenFleet();
        givenSaves();
        FleetMdmApiException refusal = new FleetMdmApiException("refused", 400, "{}", "openframe mode is not enabled");
        when(fleet.requireHostDiskEncryption(List.of(9L))).thenThrow(refusal);

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(HARBOR), USER_ID)).isSameAs(refusal);
        assertThat(saves).hasSize(2);
        assertThat(saves.get(0).savingUntil()).isNotNull();
        SavedState released = saves.get(1);
        assertThat(released.organizationIds()).containsExactly(NORTHWIND);
        assertThat(released.hostIdsSentToFleet()).containsExactly(5L, 9L);
        assertThat(released.savingUntil()).isNull();
    }

    @Test
    void updateWindowsDiskEncryption_releaseFailsAfterAFleetRefusal_passesTheRefusalOn() {
        // setup
        givenOrganizations(organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings(NORTHWIND)));
        givenWindowsMachines(Set.of(HARBOR), Map.of("m-1", HARBOR));
        when(fleetHostIdResolver.resolveAll(List.of("m-1"))).thenReturn(Map.of("m-1", 9L));
        givenFleet();
        FleetMdmApiException refusal = new FleetMdmApiException("refused", 400, "{}", "openframe mode is not enabled");
        when(fleet.requireHostDiskEncryption(List.of(9L))).thenThrow(refusal);
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenAnswer(call -> record(call.getArgument(0)))
                .thenThrow(new DataAccessResourceFailureException("mongo down"));

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(HARBOR), USER_ID)).isSameAs(refusal);
    }

    @Test
    void updateWindowsDiskEncryption_someoneElseSaving_refusedWithoutCallingFleetOrSaving() {
        // setup
        givenOrganizations(organization(HARBOR, "Harbor Logistics"));
        WindowsDiskEncryptionSettings saving = WindowsDiskEncryptionSettings.builder()
                .organizationIds(new ArrayList<>(List.of(NORTHWIND)))
                .savingUntil(Instant.now().plusSeconds(60))
                .build();
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(saving));
        givenFleet();

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(HARBOR), USER_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage(WindowsDiskEncryptionService.SAVED_ELSEWHERE);
        verifyNoInteractions(fleet, machineRepository);
        verify(settingsRepository, never()).save(any());
    }

    @Test
    void updateWindowsDiskEncryption_claimOfAnAbandonedSaveExpired_saves() {
        // setup
        givenOrganizations(organization(HARBOR, "Harbor Logistics"));
        WindowsDiskEncryptionSettings abandoned = WindowsDiskEncryptionSettings.builder()
                .savingUntil(Instant.now().minusSeconds(1))
                .build();
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(abandoned));
        givenWindowsMachines(Set.of(HARBOR), Map.of());
        when(fleetHostIdResolver.resolveAll(List.of())).thenReturn(Map.of());
        givenFleet();
        givenSaveReturnsItsArgument();

        // execution
        service.updateWindowsDiskEncryption(List.of(HARBOR), USER_ID);

        // verifications
        assertThat(saves.get(1).organizationIds()).containsExactly(HARBOR);
        assertThat(saves.get(1).savingUntil()).isNull();
    }

    @Test
    void updateWindowsDiskEncryption_anotherSaveClaimedFirst_refusedWithoutCallingFleet() {
        // setup
        givenOrganizations(organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings(NORTHWIND)));
        givenFleet();
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenThrow(new OptimisticLockingFailureException("version changed"));

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(HARBOR), USER_ID))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(fleet);
    }

    @Test
    void updateWindowsDiskEncryption_firstSavesOfTheTenantAtOnce_secondRefused() {
        // setup
        givenOrganizations(organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        givenFleet();
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenThrow(new DuplicateKeyException("tenantId"));

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(HARBOR), USER_ID))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(fleet);
    }

    @Test
    void updateWindowsDiskEncryption_finalSaveFails_keepsWhatWasSentToFleet() {
        // setup
        givenOrganizations(organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(sentToFleet(settings(NORTHWIND), 5L)));
        givenWindowsMachines(Set.of(HARBOR), Map.of("m-1", HARBOR));
        when(fleetHostIdResolver.resolveAll(List.of("m-1"))).thenReturn(Map.of("m-1", 9L));
        givenFleet();
        when(fleet.requireHostDiskEncryption(List.of(9L))).thenReturn(1L);
        when(fleet.liftHostDiskEncryption(List.of(5L))).thenReturn(1L);
        RuntimeException mongoDown = new RuntimeException("mongo down");
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenAnswer(call -> record(call.getArgument(0)))
                .thenThrow(mongoDown);

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(HARBOR), USER_ID)).isSameAs(mongoDown);
        assertThat(saves).singleElement().satisfies(state -> {
            assertThat(state.organizationIds()).containsExactly(NORTHWIND);
            assertThat(state.hostIdsSentToFleet()).containsExactly(5L, 9L);
        });
    }

    @Test
    void updateWindowsDiskEncryption_afterAnUnfinishedSave_liftsWhatFleetMayStillRequire() {
        // setup
        WindowsDiskEncryptionSettings unfinished = sentToFleet(settings(NORTHWIND), 9L, 7L);
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(unfinished));
        givenWindowsMachines(Set.of(NORTHWIND), Map.of("m-1", NORTHWIND));
        when(fleetHostIdResolver.resolveAll(List.of("m-1"))).thenReturn(Map.of("m-1", 9L));
        givenFleet();
        when(fleet.requireHostDiskEncryption(List.of(9L))).thenReturn(1L);
        when(fleet.liftHostDiskEncryption(List.of(7L))).thenReturn(1L);
        givenSaveReturnsItsArgument();

        // execution
        service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        verify(fleet).liftHostDiskEncryption(List.of(7L));
        assertThat(saves.get(1).organizationIds()).containsExactly(NORTHWIND);
        assertThat(saves.get(1).hostIdsSentToFleet()).containsExactly(9L);
    }

    @Test
    void updateWindowsDiskEncryption_pcMovedToAnOrganizationThatNeedNotEncrypt_liftsItsRequirement() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(sentToFleet(settings(NORTHWIND), 9L, 7L)));
        givenWindowsMachines(Set.of(NORTHWIND), Map.of("m-1", NORTHWIND));
        when(fleetHostIdResolver.resolveAll(List.of("m-1"))).thenReturn(Map.of("m-1", 9L));
        givenFleet();
        when(fleet.requireHostDiskEncryption(List.of(9L))).thenReturn(1L);
        when(fleet.liftHostDiskEncryption(List.of(7L))).thenReturn(1L);
        givenSaveReturnsItsArgument();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        verify(fleet).liftHostDiskEncryption(List.of(7L));
        assertThat(result.getOrganizationIds()).containsExactly(NORTHWIND);
        assertThat(saves.get(1).hostIdsSentToFleet()).containsExactly(9L);
    }

    @Test
    void updateWindowsDiskEncryption_pcOfARequiredOrganizationNotConnectedNow_keepsItsRequirement() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(sentToFleet(settings(NORTHWIND), 9L, 7L)));
        givenWindowsMachines(Set.of(NORTHWIND), List.of(
                machine("m-1", DeviceStatus.MANAGED),
                machine("m-2", DeviceStatus.MAINTENANCE),
                machine("m-3", DeviceStatus.PENDING)));
        when(fleetHostIdResolver.resolveAll(List.of("m-1", "m-2", "m-3")))
                .thenReturn(Map.of("m-1", 9L, "m-2", 7L, "m-3", 5L));
        givenFleet();
        when(fleet.requireHostDiskEncryption(List.of(9L))).thenReturn(1L);
        givenSaveReturnsItsArgument();

        // execution
        service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        verify(fleet).requireHostDiskEncryption(List.of(9L));
        verify(fleet, never()).liftHostDiskEncryption(anyList());
        assertThat(saves.get(1).hostIdsSentToFleet()).containsExactly(9L, 7L);
    }

    @Test
    void inOrganization_everyStatusButTheFrozenOnes() {
        // execution / verifications
        assertThat(WindowsDiskEncryptionService.IN_ORGANIZATION)
                .containsAll(DeviceStatus.CONNECTED)
                .contains(DeviceStatus.PENDING, DeviceStatus.MAINTENANCE)
                .doesNotContainAnyElementsOf(DeviceStatus.FROZEN);
    }

    @Test
    void updateWindowsDiskEncryption_hostStillRequired_isNotLifted() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(sentToFleet(settings(NORTHWIND), 9L, 9L)));
        givenWindowsMachines(Set.of(NORTHWIND), Map.of("m-1", NORTHWIND));
        when(fleetHostIdResolver.resolveAll(List.of("m-1"))).thenReturn(Map.of("m-1", 9L));
        givenFleet();
        when(fleet.requireHostDiskEncryption(List.of(9L))).thenReturn(1L);
        givenSaveReturnsItsArgument();

        // execution
        service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        verify(fleet, never()).liftHostDiskEncryption(anyList());
        assertThat(saves.get(0).hostIdsSentToFleet()).containsExactly(9L);
    }

    @Test
    void getWindowsDiskEncryption_savedSettings_returnsTheRequiredOrganizationsAndWhoSavedThem() {
        // setup
        Instant updatedAt = Instant.parse("2026-12-08T09:30:00Z");
        WindowsDiskEncryptionSettings saved = settings(NORTHWIND, HARBOR);
        saved.setUpdatedAt(updatedAt);
        saved.setUpdatedBy(USER_ID);
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(saved));
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), organization(HARBOR, "Harbor Logistics"));

        // execution
        WindowsDiskEncryption result = service.getWindowsDiskEncryption();

        // verifications
        assertThat(result.getOrganizationIds()).containsExactly(NORTHWIND, HARBOR);
        assertThat(result.getUpdatedAt()).isEqualTo(updatedAt);
        assertThat(result.getUpdatedBy()).isEqualTo(USER_ID);
    }

    @Test
    void getWindowsDiskEncryption_deletedOrganization_leftOutAndArchivedOneKept() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings(NORTHWIND, HARBOR, ACME, "org-gone")));
        Organization deleted = organization(HARBOR, "Harbor Logistics");
        deleted.setStatus(OrganizationStatus.DELETED);
        Organization archived = organization(ACME, "Acme");
        archived.setStatus(OrganizationStatus.ARCHIVED);
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), deleted, archived);

        // execution
        WindowsDiskEncryption result = service.getWindowsDiskEncryption();

        // verifications
        assertThat(result.getOrganizationIds()).containsExactly(NORTHWIND, ACME);
    }

    @Test
    void updateWindowsDiskEncryption_archivedOrganizationLeftOutOfTheRequest_staysRequired() {
        // setup
        Organization archived = organization(ACME, "Acme");
        archived.setStatus(OrganizationStatus.ARCHIVED);
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), archived);
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(sentToFleet(settings(NORTHWIND, ACME), 9L, 7L)));
        givenWindowsMachines(Set.of(NORTHWIND, ACME), Map.of("m-1", NORTHWIND, "m-2", ACME));
        when(fleetHostIdResolver.resolveAll(argThat((Collection<String> ids) -> Set.copyOf(ids).equals(Set.of("m-1", "m-2")))))
                .thenReturn(Map.of("m-1", 9L, "m-2", 7L));
        givenFleet();
        when(fleet.requireHostDiskEncryption(List.of(7L, 9L))).thenReturn(2L);
        givenSaveReturnsItsArgument();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        verify(fleet, never()).liftHostDiskEncryption(anyList());
        assertThat(saves.get(1).organizationIds()).containsExactly(NORTHWIND, ACME);
        assertThat(saves.get(1).hostIdsSentToFleet()).containsExactlyInAnyOrder(7L, 9L);
        assertThat(result.getOrganizationIds()).containsExactly(NORTHWIND, ACME);
    }

    @Test
    void updateWindowsDiskEncryption_archivedOrganizationNotRequiredBefore_refusedWithoutCallingFleetOrSaving() {
        // setup
        Organization archived = organization(ACME, "Acme");
        archived.setStatus(OrganizationStatus.ARCHIVED);
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), archived);

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(NORTHWIND, ACME), USER_ID))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining(ACME);
        verifyNoInteractions(fleetMdmClientProvider);
        verify(settingsRepository, never()).save(any());
    }

    @Test
    void updateWindowsDiskEncryption_deletedOrganizationSentBack_droppedAndItsHostsLifted() {
        // setup
        Organization deleted = organization(HARBOR, "Harbor Logistics");
        deleted.setStatus(OrganizationStatus.DELETED);
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), deleted);
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(sentToFleet(settings(NORTHWIND, HARBOR), 9L, 7L)));
        givenWindowsMachines(Set.of(NORTHWIND), Map.of("m-1", NORTHWIND));
        when(fleetHostIdResolver.resolveAll(List.of("m-1"))).thenReturn(Map.of("m-1", 9L));
        givenFleet();
        when(fleet.requireHostDiskEncryption(List.of(9L))).thenReturn(1L);
        when(fleet.liftHostDiskEncryption(List.of(7L))).thenReturn(1L);
        givenSaveReturnsItsArgument();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(NORTHWIND, HARBOR), USER_ID);

        // verifications
        verify(fleet).liftHostDiskEncryption(List.of(7L));
        assertThat(saves.get(1).organizationIds()).containsExactly(NORTHWIND);
        assertThat(result.getOrganizationIds()).containsExactly(NORTHWIND);
    }

    @Test
    void getOrganizations_everyOrganizationByNameWithWhetherItMustEncrypt() {
        // setup
        Organization northwind = organization(NORTHWIND, "Northwind");
        Organization acme = organization(ACME, "acme");
        Organization harbor = organization(HARBOR, "Harbor");
        when(organizationRepository.findAll()).thenReturn(List.of(northwind, acme, harbor));

        // execution
        List<DiskEncryptionOrganization> result = service.getOrganizations(List.of(HARBOR));

        // verifications
        assertThat(result).extracting(DiskEncryptionOrganization::getOrganizationId)
                .containsExactly(ACME, HARBOR, NORTHWIND);
        assertThat(result).extracting(DiskEncryptionOrganization::isRequired).containsExactly(false, true, false);
    }

    @Test
    void getOrganizations_deletedAndArchivedOrganizations_leftOut() {
        // setup
        Organization deleted = organization(HARBOR, "Harbor");
        deleted.setStatus(OrganizationStatus.DELETED);
        Organization archived = organization(ACME, "Acme");
        archived.setStatus(OrganizationStatus.ARCHIVED);
        when(organizationRepository.findAll()).thenReturn(List.of(deleted, archived, organization(NORTHWIND, "Northwind")));

        // execution
        List<DiskEncryptionOrganization> result = service.getOrganizations(List.of(HARBOR, ACME));

        // verifications
        assertThat(result).extracting(DiskEncryptionOrganization::getOrganizationId).containsExactly(NORTHWIND);
    }

    @Test
    void getOrganizations_organizationWithoutAName_last() {
        // setup
        when(organizationRepository.findAll())
                .thenReturn(List.of(organization(ACME, null), organization(NORTHWIND, "Northwind")));

        // execution
        List<DiskEncryptionOrganization> result = service.getOrganizations(List.of());

        // verifications
        assertThat(result).extracting(DiskEncryptionOrganization::getOrganizationId).containsExactly(NORTHWIND, ACME);
    }

    @Test
    void getWindowsDiskEncryption_neverSaved_noOrganizationRequired() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());

        // execution
        WindowsDiskEncryption result = service.getWindowsDiskEncryption();

        // verifications
        assertThat(result.getOrganizationIds()).isEmpty();
    }

    private void givenOrganizations(Organization... organizations) {
        Set<String> ids = Arrays.stream(organizations).map(Organization::getOrganizationId)
                .collect(Collectors.toSet());
        when(organizationRepository.findByOrganizationIdIn(argThat((Set<String> requested) -> requested.containsAll(ids))))
                .thenReturn(List.of(organizations));
    }

    private void givenWindowsMachines(Set<String> organizationIds, Map<String, String> machineOrganizations) {
        List<MachineState> machines = machineOrganizations.keySet().stream()
                .sorted()
                .map(machineId -> machine(machineId, DeviceStatus.MANAGED))
                .toList();
        givenWindowsMachines(organizationIds, machines);
    }

    private void givenWindowsMachines(Set<String> organizationIds, List<MachineState> machines) {
        List<String> inOrganization = machines.stream().map(MachineState::machineId).toList();
        List<String> connected = machines.stream()
                .filter(machine -> DeviceStatus.CONNECTED.contains(machine.status()))
                .map(MachineState::machineId)
                .toList();
        givenWindowsMachineIds(WindowsDiskEncryptionService.IN_ORGANIZATION, organizationIds, inOrganization);
        givenWindowsMachineIds(DeviceStatus.CONNECTED, organizationIds, connected);
    }

    private void givenWindowsMachineIds(Set<DeviceStatus> statuses, Set<String> organizationIds, List<String> machineIds) {
        List<MachineIdView> views = machineIds.stream().map(machineId -> (MachineIdView) () -> machineId).toList();
        when(machineRepository.findByStatusInAndOsTypeAndOrganizationIdIn(eq(statuses), eq(OsType.WINDOWS),
                argThat((Collection<String> ids) -> ids != null && Set.copyOf(ids).equals(organizationIds))))
                .thenReturn(views);
    }

    private void givenFleet() {
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
    }

    private void givenSaveReturnsItsArgument() {
        givenSaves();
    }

    private void givenSaves() {
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenAnswer(call -> record(call.getArgument(0)));
    }

    private WindowsDiskEncryptionSettings record(WindowsDiskEncryptionSettings settings) {
        saves.add(new SavedState(settings.getTenantId(), List.copyOf(settings.getOrganizationIds()),
                List.copyOf(settings.getHostIdsSentToFleet()), settings.getUpdatedBy(), settings.getUpdatedAt(),
                settings.getSavingUntil()));
        return settings;
    }

    private record SavedState(String tenantId, List<String> organizationIds, List<Long> hostIdsSentToFleet,
                              String updatedBy, Instant updatedAt, Instant savingUntil) {
    }

    private static WindowsDiskEncryptionSettings settings(String... organizationIds) {
        return WindowsDiskEncryptionSettings.builder()
                .organizationIds(new ArrayList<>(List.of(organizationIds)))
                .build();
    }

    private static WindowsDiskEncryptionSettings sentToFleet(WindowsDiskEncryptionSettings settings, Long... hostIds) {
        settings.setHostIdsSentToFleet(new ArrayList<>(List.of(hostIds)));
        return settings;
    }

    private static Organization organization(String organizationId, String name) {
        Organization organization = new Organization();
        organization.setOrganizationId(organizationId);
        organization.setName(name);
        return organization;
    }

    private static MachineState machine(String machineId, DeviceStatus status) {
        return new MachineState(machineId, status);
    }

    private record MachineState(String machineId, DeviceStatus status) {
    }
}
