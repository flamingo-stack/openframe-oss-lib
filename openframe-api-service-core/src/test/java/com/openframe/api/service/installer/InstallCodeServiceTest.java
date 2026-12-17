package com.openframe.api.service.installer;

import com.openframe.core.service.SecretKeyGenerator;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.data.repository.installer.InstallCodeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallCodeServiceTest {

    private static final String CODE = "Zyxwvutsrqponmlkjihgfedcba987654";
    private static final String CODE_ID = "code-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String USER_ID = "admin-1";
    private static final String MSP_NAME = "Acme IT";
    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String TOKEN_CODE = "TQcXKEOn9y30W22Ukai9IBfAOwXVU4oD";
    private static final String RECIPIENT = "client@example.com";

    @Mock
    private InstallCodeRepository installCodeRepository;
    @Mock
    private SecretKeyGenerator secretKeyGenerator;

    @Captor
    private ArgumentCaptor<InstallCode> codeCaptor;

    @InjectMocks
    private InstallCodeService service;

    private NewInstallerLink emailedLink;
    private NewInstallerLink copiedLink;

    @BeforeEach
    void setUp() {
        emailedLink = NewInstallerLink.builder()
                .organizationId(ORGANIZATION_ID)
                .userId(USER_ID)
                .mspName(MSP_NAME)
                .token(TOKEN)
                .recipient(RECIPIENT)
                .build();
        copiedLink = NewInstallerLink.builder()
                .organizationId(ORGANIZATION_ID)
                .userId(USER_ID)
                .mspName(MSP_NAME)
                .token(TOKEN)
                .build();
    }

    @Test
    void issue_validInput_returnsTheGeneratedCodeWithItsStoredRecord() {
        // setup
        stubCodeStored();

        // execution
        IssuedInstallCode issued = service.issue(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID, MSP_NAME);

        // verifications
        assertThat(issued.getCode()).isEqualTo(CODE);
        assertThat(issued.getInstallCode().getId()).isEqualTo(CODE_ID);
    }

    @Test
    void issue_validInput_storesOnlyTheHashOfTheCode() {
        // setup
        stubCodeStored();

        // execution
        service.issue(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID, MSP_NAME);

        // verifications
        verify(installCodeRepository).save(codeCaptor.capture());
        assertThat(codeCaptor.getValue().getCodeHash()).isEqualTo(Sha256.hex(CODE));
        assertThat(codeCaptor.getValue()).asString().doesNotContain(CODE);
    }

    @Test
    void issue_validInput_storesTheOrganizationTheAdminThePlatformAndTheName() {
        // setup
        stubCodeStored();

        // execution
        service.issue(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID, MSP_NAME);

        // verifications
        verify(installCodeRepository).save(codeCaptor.capture());
        assertThat(codeCaptor.getValue())
                .extracting(InstallCode::getOrganizationId, InstallCode::getCreatedBy, InstallCode::getPlatform,
                        InstallCode::getMspName, InstallCode::getRevokedAt, InstallCode::getLastUsedAt,
                        InstallCode::getEnrolledCount)
                .containsExactly(ORGANIZATION_ID, USER_ID, "windows", MSP_NAME, null, null, 0L);
        assertThat(codeCaptor.getValue().getCreatedAt()).isCloseTo(Instant.now(), within(5, ChronoUnit.SECONDS));
    }

    @Test
    void issue_macosPlatform_storedAsMacos() {
        // setup
        stubCodeStored();

        // execution
        service.issue(ORGANIZATION_ID, InstallerPlatform.MACOS, USER_ID, MSP_NAME);

        // verifications
        verify(installCodeRepository).save(codeCaptor.capture());
        assertThat(codeCaptor.getValue().getPlatform()).isEqualTo("macos");
    }

    @Test
    void issueForLink_token_storesOnlyTheHashesOfTheTokenAndOfItsCode() {
        // setup
        stubLinkStored();

        // execution
        service.issueForLink(emailedLink);

        // verifications
        verify(installCodeRepository).save(codeCaptor.capture());
        assertThat(codeCaptor.getValue())
                .extracting(InstallCode::getLinkTokenHash, InstallCode::getCodeHash)
                .containsExactly(Sha256.hex(TOKEN), Sha256.hex(TOKEN_CODE));
        assertThat(codeCaptor.getValue()).asString()
                .doesNotContain(TOKEN)
                .doesNotContain(TOKEN_CODE);
    }

    @Test
    void issueForLink_token_storesTheOrganizationTheAdminAndTheNameWithoutAPlatform() {
        // setup
        stubLinkStored();

        // execution
        service.issueForLink(copiedLink);

        // verifications
        verify(installCodeRepository).save(codeCaptor.capture());
        assertThat(codeCaptor.getValue())
                .extracting(InstallCode::getOrganizationId, InstallCode::getCreatedBy, InstallCode::getPlatform,
                        InstallCode::getMspName, InstallCode::getRevokedAt, InstallCode::getLastUsedAt,
                        InstallCode::getEnrolledCount)
                .containsExactly(ORGANIZATION_ID, USER_ID, null, MSP_NAME, null, null, 0L);
        assertThat(codeCaptor.getValue().getCreatedAt()).isCloseTo(Instant.now(), within(5, ChronoUnit.SECONDS));
    }

    @Test
    void issueForLink_token_returnsTheStoredCode() {
        // setup
        stubLinkStored();

        // execution
        InstallCode stored = service.issueForLink(emailedLink);

        // verifications
        assertThat(stored.getId()).isEqualTo(CODE_ID);
    }

    @Test
    void issueForLink_token_generatesNoOtherCode() {
        // setup
        stubLinkStored();

        // execution
        service.issueForLink(emailedLink);

        // verifications
        verifyNoInteractions(secretKeyGenerator);
    }

    private void stubCodeStored() {
        when(secretKeyGenerator.generate()).thenReturn(CODE);
        when(installCodeRepository.save(any(InstallCode.class))).thenAnswer(invocation -> withId(invocation.getArgument(0)));
    }

    private void stubLinkStored() {
        when(installCodeRepository.save(any(InstallCode.class))).thenAnswer(invocation -> withId(invocation.getArgument(0)));
    }

    private static InstallCode withId(InstallCode installCode) {
        installCode.setId(CODE_ID);
        return installCode;
    }
}
