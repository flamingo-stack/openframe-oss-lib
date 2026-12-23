package com.openframe.api.service.installer;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.service.OrganizationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerOrganizationsTest {

    private static final String ORGANIZATION_ID = "org-1";

    @Mock
    private OrganizationService organizationService;

    @InjectMocks
    private InstallerOrganizations installerOrganizations;

    @Test
    void requireExisting_knownOrganization_passes() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));

        // execution
        installerOrganizations.requireExisting(ORGANIZATION_ID);

        // verifications
        verify(organizationService).getOrganizationByOrganizationId(ORGANIZATION_ID);
    }

    @Test
    void requireExisting_organizationUnknownOrDeleted_throwsNotFound() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution
        NotFoundException ex = assertThrows(NotFoundException.class,
                () -> installerOrganizations.requireExisting(ORGANIZATION_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Organization not found");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_FOUND);
    }

    @Test
    void exists_knownOrganization_true() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));

        // execution
        boolean exists = installerOrganizations.exists(ORGANIZATION_ID);

        // verifications
        assertThat(exists).isTrue();
    }

    @Test
    void exists_organizationUnknownOrDeleted_false() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution
        boolean exists = installerOrganizations.exists(ORGANIZATION_ID);

        // verifications
        assertThat(exists).isFalse();
    }
}
