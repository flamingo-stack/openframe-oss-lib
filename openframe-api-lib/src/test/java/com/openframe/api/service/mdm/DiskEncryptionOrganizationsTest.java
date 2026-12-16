package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.DiskEncryptionOrganization;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.organization.OrganizationStatus;
import com.openframe.data.repository.device.mdm.DiskEncryptionDeviceRepository;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.DiskEncryptionStates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DiskEncryptionOrganizationsTest {

    private static final String NORTHWIND = "org-northwind";
    private static final String HARBOR = "org-harbor";
    private static final String ACME = "org-acme";

    @Mock private OrganizationRepository organizationRepository;
    @Mock private DiskEncryptionDeviceRepository deviceRepository;
    @Mock private WindowsDiskEncryptionSettingsRepository settingsRepository;
    @Mock private TenantIdProvider tenantIdProvider;

    @InjectMocks
    private DiskEncryptionOrganizations organizations;

    @Test
    void getOrganizations_everyOrganizationByNameWithWhetherItMustEncrypt() {
        // setup
        Organization northwind = organization(NORTHWIND, "Northwind");
        Organization acme = organization(ACME, "acme");
        Organization harbor = organization(HARBOR, "Harbor");
        when(organizationRepository.findAll()).thenReturn(List.of(northwind, acme, harbor));

        // execution
        List<DiskEncryptionOrganization> result = organizations.list(List.of(HARBOR));

        // verifications
        assertThat(result).extracting(DiskEncryptionOrganization::getOrganizationId)
                .containsExactly(ACME, HARBOR, NORTHWIND);
        assertThat(result).extracting(DiskEncryptionOrganization::isRequired).containsExactly(false, true, false);
    }

    @Test
    void getOrganizations_countsEachOrganizationsPcsInMdmAndEncrypted() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        when(organizationRepository.findAll())
                .thenReturn(List.of(organization(NORTHWIND, "Northwind"), organization(HARBOR, "Harbor")));
        when(deviceRepository.countByOrganization("tenant-1", DiskEncryptionStates.IN_MDM))
                .thenReturn(Map.of(NORTHWIND, 5));
        when(deviceRepository.countByOrganization("tenant-1", Set.of(DiskEncryptionState.ENCRYPTED)))
                .thenReturn(Map.of(NORTHWIND, 3));

        // execution
        List<DiskEncryptionOrganization> result = organizations.list(List.of(NORTHWIND));

        // verifications
        assertThat(result).extracting(DiskEncryptionOrganization::getOrganizationId).containsExactly(HARBOR, NORTHWIND);
        assertThat(result).extracting(DiskEncryptionOrganization::getDevicesInMdm).containsExactly(0, 5);
        assertThat(result).extracting(DiskEncryptionOrganization::getEncryptedDevices).containsExactly(0, 3);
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
        List<DiskEncryptionOrganization> result = organizations.list(List.of(HARBOR, ACME));

        // verifications
        assertThat(result).extracting(DiskEncryptionOrganization::getOrganizationId).containsExactly(NORTHWIND);
    }

    @Test
    void getOrganizations_organizationWithoutAName_last() {
        // setup
        when(organizationRepository.findAll())
                .thenReturn(List.of(organization(ACME, null), organization(NORTHWIND, "Northwind")));

        // execution
        List<DiskEncryptionOrganization> result = organizations.list(List.of());

        // verifications
        assertThat(result).extracting(DiskEncryptionOrganization::getOrganizationId).containsExactly(NORTHWIND, ACME);
    }

    @Test
    void required_nothingRequestedNorSaved_readsNoOrganizations() {
        // execution
        Set<String> result = organizations.required(List.of(), List.of());

        // verifications
        assertThat(result).isEmpty();
        verifyNoInteractions(organizationRepository);
    }

    @Test
    void required_activeRequestedAndArchivedSaved_bothRequired() {
        // setup
        Organization archived = organization(ACME, "Acme");
        archived.setStatus(OrganizationStatus.ARCHIVED);
        when(organizationRepository.findByOrganizationIdIn(Set.of(NORTHWIND, ACME)))
                .thenReturn(List.of(organization(NORTHWIND, "Northwind"), archived));

        // execution
        Set<String> result = organizations.required(List.of(NORTHWIND), List.of(ACME));

        // verifications
        assertThat(result).containsExactly(NORTHWIND, ACME);
    }

    @Test
    void required_unknownOrganization_refusedWithItsId() {
        // setup
        when(organizationRepository.findByOrganizationIdIn(Set.of(NORTHWIND, "org-unknown")))
                .thenReturn(List.of(organization(NORTHWIND, "Northwind")));

        // execution / verifications
        assertThatThrownBy(() -> organizations.required(List.of(NORTHWIND, "org-unknown"), List.of()))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Not an active organization of the workspace: org-unknown");
    }

    @Test
    void findSelected_savedOrganizations_deletedOnesLeftOut() {
        // setup
        WindowsDiskEncryptionSettings settings = WindowsDiskEncryptionSettings.builder()
                .organizationIds(List.of(NORTHWIND, HARBOR)).build();
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings));
        Organization deleted = organization(HARBOR, "Harbor");
        deleted.setStatus(OrganizationStatus.DELETED);
        when(organizationRepository.findByOrganizationIdIn(anySet()))
                .thenReturn(List.of(organization(NORTHWIND, "Northwind"), deleted));

        // execution
        List<String> result = organizations.findSelected();

        // verifications
        assertThat(result).containsExactly(NORTHWIND);
    }

    @Test
    void findSelected_nothingSaved_noOrganizations() {
        // setup
        when(settingsRepository.findFirstBy()).thenReturn(Optional.empty());

        // execution
        List<String> result = organizations.findSelected();

        // verifications
        assertThat(result).isEmpty();
        verifyNoInteractions(organizationRepository);
    }

    @Test
    void notDeleted_noOrganizations_readsNothing() {
        // execution
        List<String> result = organizations.notDeleted(List.of());

        // verifications
        assertThat(result).isEmpty();
        verifyNoInteractions(organizationRepository);
    }

    @Test
    void notDeleted_deletedAndMissingOrganizations_leftOutInOrder() {
        // setup
        Organization deleted = organization(HARBOR, "Harbor");
        deleted.setStatus(OrganizationStatus.DELETED);
        when(organizationRepository.findByOrganizationIdIn(anySet()))
                .thenReturn(List.of(organization(ACME, "Acme"), deleted, organization(NORTHWIND, "Northwind")));

        // execution
        List<String> result = organizations.notDeleted(List.of(NORTHWIND, HARBOR, "org-gone", ACME));

        // verifications
        assertThat(result).containsExactly(NORTHWIND, ACME);
    }

    @Test
    void notDeleted_organizationReadTwice_keptOnceByTheFirstCopy() {
        // setup
        Organization deletedCopy = organization(NORTHWIND, "Northwind");
        deletedCopy.setStatus(OrganizationStatus.DELETED);
        when(organizationRepository.findByOrganizationIdIn(Set.of(NORTHWIND)))
                .thenReturn(List.of(organization(NORTHWIND, "Northwind"), deletedCopy));

        // execution
        List<String> result = organizations.notDeleted(List.of(NORTHWIND));

        // verifications
        assertThat(result).containsExactly(NORTHWIND);
    }

    private static Organization organization(String organizationId, String name) {
        Organization organization = new Organization();
        organization.setOrganizationId(organizationId);
        organization.setName(name);
        return organization;
    }
}
