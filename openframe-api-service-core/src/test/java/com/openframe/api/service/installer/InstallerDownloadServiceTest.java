package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerFileUnavailableException;
import com.openframe.api.exception.InstallerNotAvailableException;
import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.service.OrganizationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerDownloadServiceTest {

    private static final String CODE = "Zyxwvutsrqponmlkjihgfedcba987654";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String USER_ID = "admin-1";
    private static final String MSP_NAME = "Acme IT";
    private static final String TENANT_DOMAIN = "acme.openframe.ai";
    private static final byte[] FILE = {77, 90, 1, 2, 3};

    @Mock
    private OrganizationService organizationService;
    @Mock
    private InstallerMspName installerMspName;
    @Mock
    private InstallerFileSource installerFileSource;
    @Mock
    private TenantDomainService tenantDomainService;
    @Mock
    private InstallCodeService installCodeService;

    @InjectMocks
    private InstallerDownloadService service;

    @Test
    void download_windows_returnsTheExeNamedAfterTheSlugAndTheCode() {
        // setup
        stubChecksPassed(InstallerPlatform.WINDOWS);
        stubCodeIssued(InstallerPlatform.WINDOWS);

        // execution
        InstallerDownload download = service.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID);

        // verifications
        assertThat(download.getFileName()).isEqualTo("OpenFrame-Setup_acme_Zyxwvutsrqponmlkjihgfedcba987654.exe");
        assertThat(download.getContent()).isEqualTo(FILE);
    }

    @Test
    void download_macos_returnsThePkgNamedAfterTheSlugAndTheCode() {
        // setup
        stubChecksPassed(InstallerPlatform.MACOS);
        stubCodeIssued(InstallerPlatform.MACOS);

        // execution
        InstallerDownload download = service.download(ORGANIZATION_ID, InstallerPlatform.MACOS, USER_ID);

        // verifications
        assertThat(download.getFileName()).isEqualTo("OpenFrame-Setup_acme_Zyxwvutsrqponmlkjihgfedcba987654.pkg");
    }

    @ParameterizedTest
    @CsvSource({
            "acme-it.dev1.openframe.build, acme-it",
            "Acme.OpenFrame.ai, acme",
            "localhost, localhost"
    })
    void download_tenantDomain_slugIsItsFirstLabelInLowerCase(String tenantDomain, String slug) {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));
        when(installerMspName.requireAllowed()).thenReturn(MSP_NAME);
        when(installerFileSource.file(InstallerPlatform.WINDOWS)).thenReturn(FILE);
        when(tenantDomainService.getTenantDomain()).thenReturn(tenantDomain);
        stubCodeIssued(InstallerPlatform.WINDOWS);

        // execution
        InstallerDownload download = service.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID);

        // verifications
        assertThat(download.getFileName()).isEqualTo("OpenFrame-Setup_" + slug + "_" + CODE + ".exe");
    }

    @Test
    void download_validRequest_codeIssuedOnlyAfterEveryCheckPassed() {
        // setup
        stubChecksPassed(InstallerPlatform.WINDOWS);
        stubCodeIssued(InstallerPlatform.WINDOWS);

        // execution
        service.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID);

        // verifications
        InOrder order = inOrder(organizationService, installerMspName, installerFileSource, tenantDomainService, installCodeService);
        order.verify(organizationService).getOrganizationByOrganizationId(ORGANIZATION_ID);
        order.verify(installerMspName).requireAllowed();
        order.verify(installerFileSource).file(InstallerPlatform.WINDOWS);
        order.verify(tenantDomainService).getTenantDomain();
        order.verify(installCodeService).issue(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID, MSP_NAME);
    }

    @Test
    void download_organizationUnknownOrDeleted_throwsNotFoundAndIssuesNoCode() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution
        NotFoundException ex = assertThrows(NotFoundException.class,
                () -> service.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Organization not found");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_FOUND);
        verifyNoInteractions(installerFileSource);
        verifyNoInteractions(installCodeService);
    }

    @Test
    void download_companyNameNotAllowed_throwsNotAvailableAndIssuesNoCode() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));
        when(installerMspName.requireAllowed()).thenThrow(new InstallerNotAvailableException());

        // execution
        InstallerNotAvailableException ex = assertThrows(InstallerNotAvailableException.class,
                () -> service.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Installer files are not available for this account. Contact support.");
        verifyNoInteractions(installerFileSource);
        verifyNoInteractions(installCodeService);
    }

    @Test
    void download_fileUnavailable_throwsFileUnavailableAndIssuesNoCode() {
        // setup
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));
        when(installerMspName.requireAllowed()).thenReturn(MSP_NAME);
        when(installerFileSource.file(InstallerPlatform.WINDOWS)).thenThrow(new InstallerFileUnavailableException());

        // execution
        InstallerFileUnavailableException ex = assertThrows(InstallerFileUnavailableException.class,
                () -> service.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("The installer file is not available right now. Try again later.");
        verifyNoInteractions(installCodeService);
    }

    @Test
    void fileFor_windows_returnsTheExeNamedAfterTheSlugAndTheGivenCode() {
        // setup
        when(installerFileSource.file(InstallerPlatform.WINDOWS)).thenReturn(FILE);
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);

        // execution
        InstallerDownload download = service.fileFor(CODE, InstallerPlatform.WINDOWS);

        // verifications
        assertThat(download.getFileName()).isEqualTo("OpenFrame-Setup_acme_Zyxwvutsrqponmlkjihgfedcba987654.exe");
        assertThat(download.getContent()).isEqualTo(FILE);
    }

    @Test
    void fileFor_macos_returnsThePkgNamedAfterTheSlugAndTheGivenCode() {
        // setup
        when(installerFileSource.file(InstallerPlatform.MACOS)).thenReturn(FILE);
        when(tenantDomainService.getTenantDomain()).thenReturn("Acme.OpenFrame.ai");

        // execution
        InstallerDownload download = service.fileFor(CODE, InstallerPlatform.MACOS);

        // verifications
        assertThat(download.getFileName()).isEqualTo("OpenFrame-Setup_acme_Zyxwvutsrqponmlkjihgfedcba987654.pkg");
    }

    @Test
    void fileFor_code_issuesNoCodeAndChecksNothingElse() {
        // setup
        when(installerFileSource.file(InstallerPlatform.WINDOWS)).thenReturn(FILE);
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);

        // execution
        service.fileFor(CODE, InstallerPlatform.WINDOWS);

        // verifications
        verifyNoInteractions(installCodeService, organizationService, installerMspName);
    }

    @Test
    void fileFor_fileUnavailable_throwsFileUnavailable() {
        // setup
        when(installerFileSource.file(InstallerPlatform.WINDOWS)).thenThrow(new InstallerFileUnavailableException());

        // execution
        InstallerFileUnavailableException ex = assertThrows(InstallerFileUnavailableException.class,
                () -> service.fileFor(CODE, InstallerPlatform.WINDOWS));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("The installer file is not available right now. Try again later.");
    }

    private void stubChecksPassed(InstallerPlatform platform) {
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));
        when(installerMspName.requireAllowed()).thenReturn(MSP_NAME);
        when(installerFileSource.file(platform)).thenReturn(FILE);
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
    }

    private void stubCodeIssued(InstallerPlatform platform) {
        when(installCodeService.issue(ORGANIZATION_ID, platform, USER_ID, MSP_NAME))
                .thenReturn(new IssuedInstallCode(CODE, new InstallCode()));
    }
}
