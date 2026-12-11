package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerFileUnavailableException;
import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.core.exception.ErrorCode;
import com.openframe.data.document.installer.InstallerPlatform;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerFileSourceTest {

    private static final String TENANT_DOMAIN = "acme.openframe.ai";
    private static final String URL_TEMPLATE = "https://{tenantDomain}/v0/api/assets/download?agent=installer&platform={platform}";
    private static final String WINDOWS_URL = "https://acme.openframe.ai/v0/api/assets/download?agent=installer&platform=windows";
    private static final String MACOS_URL = "https://acme.openframe.ai/v0/api/assets/download?agent=installer&platform=macos";
    private static final byte[] WINDOWS_FILE = {77, 90, 1, 2, 3};
    private static final byte[] MACOS_FILE = {120, 97, 114, 33};
    private static final String MESSAGE = "The installer file is not available right now. Try again later.";

    @Mock
    private InstallerFileClient installerFileClient;
    @Mock
    private TenantDomainService tenantDomainService;
    @Spy
    private InstallerFileProperties properties = new InstallerFileProperties();

    @InjectMocks
    private InstallerFileSource installerFileSource;

    @BeforeEach
    void setUp() {
        properties.setUrlTemplate(URL_TEMPLATE);
    }

    @Test
    void file_windows_fetchedFromTheAssetEndpointOfTheTenantHost() {
        // setup
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(installerFileClient.fetch(WINDOWS_URL)).thenReturn(WINDOWS_FILE);

        // execution
        byte[] file = installerFileSource.file(InstallerPlatform.WINDOWS);

        // verifications
        assertThat(file).isEqualTo(WINDOWS_FILE);
    }

    @Test
    void file_macos_fetchedWithTheMacosPlatform() {
        // setup
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(installerFileClient.fetch(MACOS_URL)).thenReturn(MACOS_FILE);

        // execution
        byte[] file = installerFileSource.file(InstallerPlatform.MACOS);

        // verifications
        assertThat(file).isEqualTo(MACOS_FILE);
    }

    @Test
    void file_secondCallWithinTheDefaultCacheTime_fetchedOnce() {
        // setup
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(installerFileClient.fetch(WINDOWS_URL)).thenReturn(WINDOWS_FILE);
        installerFileSource.file(InstallerPlatform.WINDOWS);

        // execution
        byte[] file = installerFileSource.file(InstallerPlatform.WINDOWS);

        // verifications
        assertThat(file).isEqualTo(WINDOWS_FILE);
        assertThat(properties.getCacheTtl()).isEqualTo(Duration.ofMinutes(5));
        verify(installerFileClient).fetch(WINDOWS_URL);
    }

    @Test
    void file_cacheTimeElapsed_fetchedAgain() {
        // setup
        properties.setCacheTtl(Duration.ZERO);
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(installerFileClient.fetch(WINDOWS_URL)).thenReturn(WINDOWS_FILE);
        installerFileSource.file(InstallerPlatform.WINDOWS);

        // execution
        installerFileSource.file(InstallerPlatform.WINDOWS);

        // verifications
        verify(installerFileClient, times(2)).fetch(WINDOWS_URL);
    }

    @Test
    void file_otherPlatformCached_fetchedForThisPlatform() {
        // setup
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(installerFileClient.fetch(WINDOWS_URL)).thenReturn(WINDOWS_FILE);
        when(installerFileClient.fetch(MACOS_URL)).thenReturn(MACOS_FILE);
        installerFileSource.file(InstallerPlatform.WINDOWS);

        // execution
        byte[] file = installerFileSource.file(InstallerPlatform.MACOS);

        // verifications
        assertThat(file).isEqualTo(MACOS_FILE);
    }

    @Test
    void file_fetchFails_throwsFileUnavailable() {
        // setup
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(installerFileClient.fetch(WINDOWS_URL)).thenThrow(new IllegalStateException("connect timed out"));

        // execution
        InstallerFileUnavailableException ex = assertThrows(InstallerFileUnavailableException.class,
                () -> installerFileSource.file(InstallerPlatform.WINDOWS));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_FILE_UNAVAILABLE);
    }

    @Test
    void file_emptyFile_throwsFileUnavailable() {
        // setup
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(installerFileClient.fetch(WINDOWS_URL)).thenReturn(new byte[0]);

        // execution
        InstallerFileUnavailableException ex = assertThrows(InstallerFileUnavailableException.class,
                () -> installerFileSource.file(InstallerPlatform.WINDOWS));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
    }

    @Test
    void file_noFileReturned_throwsFileUnavailable() {
        // setup
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(installerFileClient.fetch(WINDOWS_URL)).thenReturn(null);

        // execution
        InstallerFileUnavailableException ex = assertThrows(InstallerFileUnavailableException.class,
                () -> installerFileSource.file(InstallerPlatform.WINDOWS));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
    }

    @Test
    void file_fetchSucceedsAfterAFailure_returnsTheFile() {
        // setup
        when(tenantDomainService.getTenantDomain()).thenReturn(TENANT_DOMAIN);
        when(installerFileClient.fetch(WINDOWS_URL))
                .thenThrow(new IllegalStateException("connect timed out"))
                .thenReturn(WINDOWS_FILE);
        assertThrows(InstallerFileUnavailableException.class, () -> installerFileSource.file(InstallerPlatform.WINDOWS));

        // execution
        byte[] file = installerFileSource.file(InstallerPlatform.WINDOWS);

        // verifications
        assertThat(file).isEqualTo(WINDOWS_FILE);
    }
}
