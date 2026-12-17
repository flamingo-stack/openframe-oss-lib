package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerFileUnavailableException;
import com.openframe.api.exception.InstallerLinkNotFoundException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.repository.installer.InstallCodeRepository;
import com.openframe.data.service.OrganizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerLinkFileServiceTest {

    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String TOKEN_CODE = "TQcXKEOn9y30W22Ukai9IBfAOwXVU4oD";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String MSP_NAME = "Acme IT";
    private static final String NOT_FOUND = "This installer link is no longer valid.";
    private static final byte[] FILE = {77, 90, 1, 2, 3};

    @Mock
    private InstallCodeRepository installCodeRepository;
    @Mock
    private OrganizationService organizationService;
    @Mock
    private InstallerDownloadService installerDownloadService;

    @InjectMocks
    private InstallerLinkFileService service;

    private InstallCode linkCode;

    @BeforeEach
    void setUp() {
        linkCode = new InstallCode();
        linkCode.setOrganizationId(ORGANIZATION_ID);
        linkCode.setMspName(MSP_NAME);
    }

    @Test
    void mspNameOf_liveLink_returnsTheNameStoredWithTheLink() {
        // setup
        stubLiveLink();

        // execution
        String mspName = service.mspNameOf(TOKEN);

        // verifications
        assertThat(mspName).isEqualTo(MSP_NAME);
    }

    @Test
    void mspNameOf_unknownToken_throwsLinkNotFound() {
        // setup
        when(installCodeRepository.findByLinkTokenHash(Sha256.hex(TOKEN))).thenReturn(Optional.empty());

        // execution
        InstallerLinkNotFoundException ex = assertThrows(InstallerLinkNotFoundException.class,
                () -> service.mspNameOf(TOKEN));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_LINK_NOT_FOUND);
        assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void mspNameOf_revokedLink_throwsLinkNotFoundWithoutLookingUpTheOrganization() {
        // setup
        linkCode.setRevokedAt(Instant.now());
        when(installCodeRepository.findByLinkTokenHash(Sha256.hex(TOKEN))).thenReturn(Optional.of(linkCode));

        // execution
        InstallerLinkNotFoundException ex = assertThrows(InstallerLinkNotFoundException.class,
                () -> service.mspNameOf(TOKEN));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
        verifyNoInteractions(organizationService);
    }

    @Test
    void mspNameOf_organizationOfTheLinkGone_throwsLinkNotFound() {
        // setup
        when(installCodeRepository.findByLinkTokenHash(Sha256.hex(TOKEN))).thenReturn(Optional.of(linkCode));
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution
        InstallerLinkNotFoundException ex = assertThrows(InstallerLinkNotFoundException.class,
                () -> service.mspNameOf(TOKEN));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aE", "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEuX",
            "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aE-", "..%2F..%2Finstaller%2Fdownload%3Fx"})
    void mspNameOf_tokenNotShapedLikeAToken_throwsLinkNotFoundWithoutLookup(String token) {
        // setup

        // execution
        InstallerLinkNotFoundException ex = assertThrows(InstallerLinkNotFoundException.class,
                () -> service.mspNameOf(token));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
        verifyNoInteractions(installCodeRepository);
    }

    @Test
    void file_liveLink_returnsTheFileNamedWithTheCodeOfTheToken() {
        // setup
        stubLiveLink();
        InstallerDownload download = new InstallerDownload("OpenFrame-Setup_acme_" + TOKEN_CODE + ".exe", FILE);
        when(installerDownloadService.fileFor(TOKEN_CODE, InstallerPlatform.WINDOWS)).thenReturn(download);

        // execution
        InstallerDownload file = service.file(TOKEN, InstallerPlatform.WINDOWS);

        // verifications
        assertThat(file).isSameAs(download);
    }

    @Test
    void file_revokedLink_throwsLinkNotFoundWithoutFetchingTheFile() {
        // setup
        linkCode.setRevokedAt(Instant.now());
        when(installCodeRepository.findByLinkTokenHash(Sha256.hex(TOKEN))).thenReturn(Optional.of(linkCode));

        // execution
        InstallerLinkNotFoundException ex = assertThrows(InstallerLinkNotFoundException.class,
                () -> service.file(TOKEN, InstallerPlatform.MACOS));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
        verifyNoInteractions(installerDownloadService);
    }

    @Test
    void file_unknownToken_throwsLinkNotFoundWithoutFetchingTheFile() {
        // setup
        when(installCodeRepository.findByLinkTokenHash(Sha256.hex(TOKEN))).thenReturn(Optional.empty());

        // execution
        InstallerLinkNotFoundException ex = assertThrows(InstallerLinkNotFoundException.class,
                () -> service.file(TOKEN, InstallerPlatform.WINDOWS));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
        verifyNoInteractions(installerDownloadService);
    }

    @Test
    void file_fileUnavailable_throwsFileUnavailable() {
        // setup
        stubLiveLink();
        when(installerDownloadService.fileFor(TOKEN_CODE, InstallerPlatform.WINDOWS))
                .thenThrow(new InstallerFileUnavailableException());

        // execution
        InstallerFileUnavailableException ex = assertThrows(InstallerFileUnavailableException.class,
                () -> service.file(TOKEN, InstallerPlatform.WINDOWS));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("The installer file is not available right now. Try again later.");
    }

    private void stubLiveLink() {
        when(installCodeRepository.findByLinkTokenHash(Sha256.hex(TOKEN))).thenReturn(Optional.of(linkCode));
        when(organizationService.getOrganizationByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(new Organization()));
    }
}
