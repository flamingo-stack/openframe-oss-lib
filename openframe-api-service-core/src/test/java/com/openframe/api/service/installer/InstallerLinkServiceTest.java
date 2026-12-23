package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerFileUnavailableException;
import com.openframe.api.exception.InstallerLinkEmailUnavailableException;
import com.openframe.api.exception.InstallerNotAvailableException;
import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.core.service.SecretKeyGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerLinkServiceTest {

    private static final String ORGANIZATION_ID = "org-1";
    private static final String USER_ID = "admin-1";
    private static final String MSP_NAME = "Acme IT";
    private static final String TENANT_DOMAIN = "acme.openframe.ai";
    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String LINK = "https://acme.openframe.ai/install/?token=Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String EMAIL = "client@example.com";

    @Mock
    private InstallerOrganizations installerOrganizations;
    @Mock
    private InstallerMspName installerMspName;
    @Mock
    private TenantDomainService tenantDomainService;
    @Mock
    private SecretKeyGenerator secretKeyGenerator;
    @Mock
    private InstallCodeService installCodeService;

    @Captor
    private ArgumentCaptor<NewInstallerLink> newLinkCaptor;

    @InjectMocks
    private InstallerLinkService service;

    @Test
    void create_noEmail_returnsTheLinkOnTheTenantHost() {
        // setup
        stubChecksPassed();

        // execution
        InstallerLink link = service.create(ORGANIZATION_ID, null, USER_ID);

        // verifications
        assertThat(link.getLink()).isEqualTo(LINK);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void create_noEmail_storesTheCodeOfTheLink(String email) {
        // setup
        stubChecksPassed();

        // execution
        service.create(ORGANIZATION_ID, email, USER_ID);

        // verifications
        verify(installCodeService).issueForLink(newLinkCaptor.capture());
        assertThat(newLinkCaptor.getValue())
                .extracting(NewInstallerLink::getOrganizationId, NewInstallerLink::getUserId, NewInstallerLink::getMspName,
                        NewInstallerLink::getToken)
                .containsExactly(ORGANIZATION_ID, USER_ID, MSP_NAME, TOKEN);
    }

    @Test
    void create_email_throwsUnavailableAndCreatesNothing() {
        // setup

        // execution
        InstallerLinkEmailUnavailableException ex = assertThrows(InstallerLinkEmailUnavailableException.class,
                () -> service.create(ORGANIZATION_ID, EMAIL, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("The email could not be sent. Copy the link instead.");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_LINK_EMAIL_UNAVAILABLE);
        verifyNoInteractions(installerOrganizations, installerMspName, secretKeyGenerator, installCodeService);
    }

    @Test
    void create_organizationUnknownOrDeleted_throwsNotFoundAndCreatesNothing() {
        // setup
        doThrow(new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found"))
                .when(installerOrganizations).requireExisting(ORGANIZATION_ID);

        // execution
        NotFoundException ex = assertThrows(NotFoundException.class,
                () -> service.create(ORGANIZATION_ID, null, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Organization not found");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_FOUND);
        verifyNoInteractions(installerMspName, secretKeyGenerator, installCodeService);
    }

    @Test
    void create_companyNameNotAllowed_throwsNotAvailableAndCreatesNothing() {
        // setup
        when(installerMspName.requireAllowed()).thenThrow(new InstallerNotAvailableException());

        // execution
        InstallerNotAvailableException ex = assertThrows(InstallerNotAvailableException.class,
                () -> service.create(ORGANIZATION_ID, null, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Installer files are not available for this account. Contact support.");
        verifyNoInteractions(secretKeyGenerator, installCodeService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "acme.openframe.ai:443", "acme.openframe.ai/x", ".openframe.ai", "acme openframe.ai",
            "evil.example@acme.openframe.ai"})
    void create_tenantDomainNotAHostName_throwsUnavailableAndCreatesNothing(String tenantDomain) {
        // setup
        when(installerMspName.requireAllowed()).thenReturn(MSP_NAME);
        when(tenantDomainService.getTenantDomain()).thenReturn(tenantDomain);

        // execution
        InstallerFileUnavailableException ex = assertThrows(InstallerFileUnavailableException.class,
                () -> service.create(ORGANIZATION_ID, null, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("The installer file is not available right now. Try again later.");
        verifyNoInteractions(installCodeService);
    }

    private void stubChecksPassed() {
        when(installerMspName.requireAllowed()).thenReturn(MSP_NAME);
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(secretKeyGenerator.generate()).thenReturn(TOKEN);
    }
}
