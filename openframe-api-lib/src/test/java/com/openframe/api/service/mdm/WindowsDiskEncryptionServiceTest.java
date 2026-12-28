package com.openframe.api.service.mdm;

import com.openframe.core.access.SystemJob;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.springframework.security.core.context.SecurityContextHolder;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.InternalException;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.organization.OrganizationStatus;
import com.openframe.data.repository.device.mdm.DiskEncryptionDeviceRepository;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.WindowsDiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.FleetMdmClient.DiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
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
    @Mock private WindowsDiskEncryptionHosts windowsDiskEncryptionHosts;
    @Mock private FleetMdmClientProvider fleetMdmClientProvider;
    @Mock private FleetMdmClient fleet;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private DiskEncryptionDeviceRepository deviceRepository;
    @Mock private WindowsDiskEncryptionDevices windowsDiskEncryptionDevices;

    private final List<SavedState> saves = new ArrayList<>();

    private WindowsDiskEncryptionService service;

    @BeforeEach
    void setUp() {
        service = new WindowsDiskEncryptionService(settingsRepository,
                new DiskEncryptionOrganizations(organizationRepository, deviceRepository, settingsRepository, tenantIdProvider),
                windowsDiskEncryptionHosts, fleetMdmClientProvider, tenantIdProvider, windowsDiskEncryptionDevices);
    }

    @Test
    void updateWindowsDiskEncryption_firstSave_savesTheIntentThenReplacesTheHostsInFleetWithItsGeneration() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        givenHosts(Set.of(NORTHWIND, HARBOR), 7L, 9L);
        givenFleet();
        when(fleet.replaceHostDiskEncryption(List.of(7L, 9L), 1L)).thenReturn(new DiskEncryptionHosts(2, 2, 0));
        givenSaves();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(NORTHWIND, HARBOR), USER_ID);

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(7L, 9L), 1L);
        assertThat(saves).hasSize(1);
        SavedState saved = saves.getFirst();
        assertThat(saved.tenantId()).isEqualTo("tenant-1");
        assertThat(saved.organizationIds()).containsExactly(NORTHWIND, HARBOR);
        assertThat(saved.generation()).isEqualTo(1L);
        assertThat(saved.updatedBy()).isEqualTo(USER_ID);
        assertThat(saved.updatedAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        assertThat(result.getOrganizationIds()).containsExactly(NORTHWIND, HARBOR);
    }

    @Test
    void updateWindowsDiskEncryption_organizationTakenOut_sendsOnlyTheHostsStillRequiredWithTheNextGeneration() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(NORTHWIND, HARBOR), 3L)));
        givenHosts(Set.of(NORTHWIND), 9L);
        givenFleet();
        when(fleet.replaceHostDiskEncryption(List.of(9L), 4L)).thenReturn(new DiskEncryptionHosts(1, 0, 1));
        givenSaves();

        // execution
        service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(9L), 4L);
        assertThat(saves.getFirst().organizationIds()).containsExactly(NORTHWIND);
        assertThat(saves.getFirst().generation()).isEqualTo(4L);
    }

    @Test
    void updateWindowsDiskEncryption_expectedGenerationIsTheSaved_savesTheNextGeneration() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(NORTHWIND), 3L)));
        givenHosts(Set.of(NORTHWIND, HARBOR), 7L, 9L);
        givenFleet();
        when(fleet.replaceHostDiskEncryption(List.of(7L, 9L), 4L)).thenReturn(new DiskEncryptionHosts(2, 1, 0));
        givenSaves();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(NORTHWIND, HARBOR), USER_ID, 3L);

        // verifications
        assertThat(saves).singleElement().satisfies(saved -> {
            assertThat(saved.organizationIds()).containsExactly(NORTHWIND, HARBOR);
            assertThat(saved.generation()).isEqualTo(4L);
        });
        assertThat(result.getGeneration()).isEqualTo(4L);
    }

    @Test
    void updateWindowsDiskEncryption_noSettingsYetAndExpectedGenerationZero_savesTheFirstGeneration() {
        // setup
        givenOrganizations(organization(ACME, "Acme"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        givenHosts(Set.of(ACME));
        givenFleet();
        when(fleet.replaceHostDiskEncryption(List.of(), 1L)).thenReturn(new DiskEncryptionHosts(0, 0, 0));
        givenSaves();

        // execution
        service.updateWindowsDiskEncryption(List.of(ACME), USER_ID, 0L);

        // verifications
        assertThat(saves).singleElement().satisfies(saved -> assertThat(saved.generation()).isEqualTo(1L));
    }

    @Test
    void updateWindowsDiskEncryption_settingsSavedSinceTheExpectedGeneration_refusedWithoutCallingFleetOrSaving() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(NORTHWIND, HARBOR), 4L)));

        // execution
        Throwable thrown = catchThrowable(() -> service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID, 3L));

        // verifications
        assertThat(thrown)
                .isInstanceOf(ConflictException.class)
                .hasMessage(WindowsDiskEncryptionService.CHANGED_MEANWHILE);
        verifyNoInteractions(organizationRepository, fleetMdmClientProvider);
        verify(settingsRepository, never()).save(any(WindowsDiskEncryptionSettings.class));
    }

    @Test
    void updateWindowsDiskEncryption_expectedGenerationAndBlankOrganizationId_refusedWithoutReading() {
        // setup
        List<String> ids = new ArrayList<>();
        ids.add(" ");

        // execution
        Throwable thrown = catchThrowable(() -> service.updateWindowsDiskEncryption(ids, USER_ID, 0L));

        // verifications
        assertThat(thrown)
                .isInstanceOf(BadRequestException.class)
                .hasMessage("An organization id is blank");
        verifyNoInteractions(settingsRepository, fleetMdmClientProvider);
    }

    @Test
    void updateWindowsDiskEncryption_noOrganizations_sendsAnEmptySet() {
        // setup
        givenOrganizations(organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(HARBOR), 2L)));
        givenFleet();
        when(fleet.replaceHostDiskEncryption(List.of(), 3L)).thenReturn(new DiskEncryptionHosts(0, 0, 1));
        givenSaves();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(), USER_ID);

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(), 3L);
        assertThat(result.getOrganizationIds()).isEmpty();
    }

    @Test
    void updateWindowsDiskEncryption_organizationWithoutWindowsHosts_stillReplacesTheSetInFleet() {
        // setup
        givenOrganizations(organization(ACME, "Acme"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        givenHosts(Set.of(ACME));
        givenFleet();
        when(fleet.replaceHostDiskEncryption(List.of(), 1L)).thenReturn(new DiskEncryptionHosts(0, 0, 0));
        givenSaves();

        // execution
        service.updateWindowsDiskEncryption(List.of(ACME), USER_ID);

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(), 1L);
        assertThat(saves.getFirst().organizationIds()).containsExactly(ACME);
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
    void updateWindowsDiskEncryption_fleetRefuses_keepsTheSavedIntentAndPassesTheRefusalOn() {
        // setup
        givenOrganizations(organization(HARBOR, "Harbor Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(NORTHWIND), 5L)));
        givenHosts(Set.of(HARBOR), 9L);
        givenFleet();
        givenSaves();
        FleetMdmApiException refusal = new FleetMdmApiException("refused", 400, "{}", "openframe mode is not enabled");
        when(fleet.replaceHostDiskEncryption(List.of(9L), 6L)).thenThrow(refusal);

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(HARBOR), USER_ID)).isSameAs(refusal);
        assertThat(saves).hasSize(1);
        assertThat(saves.getFirst().organizationIds()).containsExactly(HARBOR);
        assertThat(saves.getFirst().generation()).isEqualTo(6L);
    }

    @Test
    void updateWindowsDiskEncryption_fleetUnreachable_keepsTheSavedIntentAndPassesTheFailureOn() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(NORTHWIND), 1L)));
        givenHosts(Set.of(NORTHWIND), 9L);
        givenFleet();
        givenSaves();
        FleetMdmException unreachable = new FleetMdmException("Fleet is unreachable");
        when(fleet.replaceHostDiskEncryption(List.of(9L), 2L)).thenThrow(unreachable);

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID)).isSameAs(unreachable);
        assertThat(saves).hasSize(1);
    }

    @Test
    void updateWindowsDiskEncryption_fleetAppliedANewerSave_returnsTheSettingsSavedNow() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), organization(HARBOR, "Harbor Logistics"));
        WindowsDiskEncryptionSettings newer = generation(settings(HARBOR), 3L);
        newer.setUpdatedBy("user-2");
        when(settingsRepository.findFirstBy())
                .thenReturn(Optional.of(generation(settings(HARBOR), 1L)), Optional.of(newer));
        givenHosts(Set.of(NORTHWIND), 9L);
        givenFleet();
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(9L), 2L))
                .thenThrow(new FleetMdmApiException("stale", 409, "{}", "Windows disk encryption generation is stale"));

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        assertThat(result.getOrganizationIds()).containsExactly(HARBOR);
        assertThat(result.getUpdatedBy()).isEqualTo("user-2");
    }

    @Test
    void updateWindowsDiskEncryption_fleetAheadOfEveryGenerationOpenFrameSaved_failsAndSaysSo() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy())
                .thenReturn(Optional.of(generation(settings(NORTHWIND), 1L)), Optional.of(generation(settings(NORTHWIND), 2L)));
        givenHosts(Set.of(NORTHWIND), 9L);
        givenFleet();
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(9L), 2L))
                .thenThrow(new FleetMdmApiException("stale", 409, "{}", "Windows disk encryption generation is stale"));

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID))
                .isInstanceOf(InternalException.class)
                .hasMessage(WindowsDiskEncryptionService.FLEET_AHEAD);
    }

    @Test
    void updateWindowsDiskEncryption_fleetStaleAndSettingsGone_failsAndSaysSo() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy())
                .thenReturn(Optional.of(generation(settings(NORTHWIND), 1L)), Optional.empty());
        givenHosts(Set.of(NORTHWIND), 9L);
        givenFleet();
        givenSaves();
        when(fleet.replaceHostDiskEncryption(List.of(9L), 2L))
                .thenThrow(new FleetMdmApiException("stale", 409, "{}", "Windows disk encryption generation is stale"));

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID))
                .isInstanceOf(InternalException.class);
    }

    @Test
    void updateWindowsDiskEncryption_changedMeanwhile_refusedWithoutCallingFleet() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(NORTHWIND), 1L)));
        givenFleet();
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenThrow(new OptimisticLockingFailureException("version changed"));

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage(WindowsDiskEncryptionService.CHANGED_MEANWHILE);
        verify(fleet, never()).replaceHostDiskEncryption(anyList(), anyLong());
    }

    @Test
    void updateWindowsDiskEncryption_firstSavesOfTheTenantAtOnce_secondRefusedWithoutCallingFleet() {
        // setup
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        givenFleet();
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenThrow(new DuplicateKeyException("tenantId"));

        // execution / verifications
        assertThatThrownBy(() -> service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID))
                .isInstanceOf(ConflictException.class);
        verify(fleet, never()).replaceHostDiskEncryption(anyList(), anyLong());
    }

    @Test
    void getWindowsDiskEncryption_savedSettings_returnsTheRequiredOrganizationsAndWhoSavedThem() {
        // setup
        Instant updatedAt = Instant.parse("2026-12-08T09:30:00Z");
        WindowsDiskEncryptionSettings saved = generation(settings(NORTHWIND, HARBOR), 6L);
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
        assertThat(result.getGeneration()).isEqualTo(6L);
    }

    @Test
    void getWindowsDiskEncryption_countsThePcsOfTheRequiredOrganizationsByState() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings(NORTHWIND, HARBOR)));
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), organization(HARBOR, "Harbor Logistics"));
        when(windowsDiskEncryptionDevices.countByState(List.of(NORTHWIND, HARBOR))).thenReturn(Map.of(
                DiskEncryptionState.ENCRYPTED, 4, DiskEncryptionState.ENCRYPTING, 3, DiskEncryptionState.VERIFYING, 2,
                DiskEncryptionState.PENDING, 1, DiskEncryptionState.FAILED, 5));

        // execution
        WindowsDiskEncryption result = service.getWindowsDiskEncryption();

        // verifications
        assertThat(result.getEncrypted()).isEqualTo(4);
        assertThat(result.getEncrypting()).isEqualTo(3);
        assertThat(result.getVerifying()).isEqualTo(2);
        assertThat(result.getPending()).isEqualTo(1);
        assertThat(result.getFailed()).isEqualTo(5);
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
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(NORTHWIND, ACME), 1L)));
        givenHosts(Set.of(NORTHWIND, ACME), 7L, 9L);
        givenFleet();
        when(fleet.replaceHostDiskEncryption(List.of(7L, 9L), 2L)).thenReturn(new DiskEncryptionHosts(2, 0, 0));
        givenSaves();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(7L, 9L), 2L);
        assertThat(saves.getFirst().organizationIds()).containsExactly(NORTHWIND, ACME);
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
    void updateWindowsDiskEncryption_deletedOrganizationSentBack_droppedAndItsHostsLeftOut() {
        // setup
        Organization deleted = organization(HARBOR, "Harbor Logistics");
        deleted.setStatus(OrganizationStatus.DELETED);
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"), deleted);
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(NORTHWIND, HARBOR), 1L)));
        givenHosts(Set.of(NORTHWIND), 9L);
        givenFleet();
        when(fleet.replaceHostDiskEncryption(List.of(9L), 2L)).thenReturn(new DiskEncryptionHosts(1, 0, 1));
        givenSaves();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(NORTHWIND, HARBOR), USER_ID);

        // verifications
        verify(fleet).replaceHostDiskEncryption(List.of(9L), 2L);
        assertThat(saves.getFirst().organizationIds()).containsExactly(NORTHWIND);
        assertThat(result.getOrganizationIds()).containsExactly(NORTHWIND);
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

    @Test
    void updateWindowsDiskEncryption_personLimitedToNorthwind_keepsHarborsRequirementAndItsHostsInFleet() {
        // setup
        signInScopedTo(NORTHWIND);
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(NORTHWIND, HARBOR), 3L)));
        List<Boolean> lookedUpAsSystem = new ArrayList<>();
        when(windowsDiskEncryptionHosts.fleetHostIds(argThat((Collection<String> ids) -> ids != null
                && Set.copyOf(ids).equals(Set.of(NORTHWIND, HARBOR))))).thenAnswer(call -> {
                    lookedUpAsSystem.add(SystemJob.isRunning());
                    return List.of(7L, 9L);
                });
        givenFleet();
        when(fleet.replaceHostDiskEncryption(List.of(7L, 9L), 4L)).thenReturn(new DiskEncryptionHosts(2, 0, 0));
        givenSaves();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(NORTHWIND), USER_ID);

        // verifications
        assertThat(saves.getFirst().organizationIds()).containsExactlyInAnyOrder(NORTHWIND, HARBOR);
        assertThat(lookedUpAsSystem).containsExactly(true);
        verify(fleet).replaceHostDiskEncryption(List.of(7L, 9L), 4L);
        assertThat(result.getOrganizationIds()).containsExactly(NORTHWIND);
    }

    @Test
    void updateWindowsDiskEncryption_personLimitedToNorthwindTurnsItOff_onlyNorthwindIsLifted() {
        // setup
        signInScopedTo(NORTHWIND);
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(generation(settings(NORTHWIND, HARBOR), 3L)));
        givenOrganizations(organization(NORTHWIND, "Northwind Logistics"));
        givenHosts(Set.of(HARBOR), 9L);
        givenFleet();
        when(fleet.replaceHostDiskEncryption(List.of(9L), 4L)).thenReturn(new DiskEncryptionHosts(1, 0, 1));
        givenSaves();

        // execution
        WindowsDiskEncryption result = service.updateWindowsDiskEncryption(List.of(), USER_ID);

        // verifications
        assertThat(saves.getFirst().organizationIds()).containsExactly(HARBOR);
        verify(fleet).replaceHostDiskEncryption(List.of(9L), 4L);
        assertThat(result.getOrganizationIds()).isEmpty();
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static void signInScopedTo(String... organizationIds) {
        AuthPrincipal principal = AuthPrincipal.builder().id(USER_ID).roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of(organizationIds)));
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }

    private void givenOrganizations(Organization... organizations) {
        Set<String> ids = Arrays.stream(organizations).map(Organization::getOrganizationId)
                .collect(Collectors.toSet());
        when(organizationRepository.findByOrganizationIdIn(argThat((Set<String> requested) -> requested != null
                && requested.stream().anyMatch(ids::contains))))
                .thenReturn(List.of(organizations));
    }

    private void givenHosts(Set<String> organizationIds, Long... hostIds) {
        when(windowsDiskEncryptionHosts.fleetHostIds(argThat((Collection<String> ids) -> ids != null
                && Set.copyOf(ids).equals(organizationIds)))).thenReturn(List.of(hostIds));
    }

    private void givenFleet() {
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
    }

    private void givenSaves() {
        when(settingsRepository.save(any(WindowsDiskEncryptionSettings.class)))
                .thenAnswer(call -> record(call.getArgument(0)));
    }

    private WindowsDiskEncryptionSettings record(WindowsDiskEncryptionSettings settings) {
        saves.add(new SavedState(settings.getTenantId(), List.copyOf(settings.getOrganizationIds()),
                settings.getGeneration(), settings.getUpdatedBy(), settings.getUpdatedAt()));
        return settings;
    }

    private record SavedState(String tenantId, List<String> organizationIds, long generation, String updatedBy,
                              Instant updatedAt) {
    }

    private static WindowsDiskEncryptionSettings settings(String... organizationIds) {
        return WindowsDiskEncryptionSettings.builder()
                .organizationIds(new ArrayList<>(List.of(organizationIds)))
                .build();
    }

    private static WindowsDiskEncryptionSettings generation(WindowsDiskEncryptionSettings settings, long generation) {
        settings.setGeneration(generation);
        return settings;
    }

    private static Organization organization(String organizationId, String name) {
        Organization organization = new Organization();
        organization.setOrganizationId(organizationId);
        organization.setName(name);
        return organization;
    }
}
