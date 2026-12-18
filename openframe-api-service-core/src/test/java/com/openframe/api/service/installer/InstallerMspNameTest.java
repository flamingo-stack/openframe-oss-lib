package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerNotAvailableException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.installer.InstallerNamePolicy;
import com.openframe.core.installer.InstallerNameRule;
import com.openframe.core.installer.InstallerNameVerdict;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.repository.tenant.TenantRepository;
import com.openframe.data.service.TenantIdProvider;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class InstallerMspNameTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MESSAGE = "Installer files are not available for this account. Contact support.";
    private static final String SLUG = "acme";

    @Mock
    private TenantIdProvider tenantIdProvider;
    @Mock
    private TenantRepository tenantRepository;
    @Mock
    private InstallerTenantSlug installerTenantSlug;
    @Mock
    private InstallerNamePolicy installerNamePolicy;
    @Spy
    private Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @InjectMocks
    private InstallerMspName installerMspName;

    private Tenant tenant;

    @BeforeEach
    void setUp() {
        tenant = new Tenant();
        tenant.setId(TENANT_ID);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Acme IT",
            "A1",
            "Müller & Söhne (Nord), Ltd.",
            "O'Brien’s \"Managed\" IT-Services",
            "Aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    })
    void requireAllowed_nameWithinTheSignupRule_returnsIt(String name) {
        // setup
        stubTenantNamed(name);
        stubNameCheckAllows(name);

        // execution
        String allowed = installerMspName.requireAllowed();

        // verifications
        assertThat(allowed).isEqualTo(name);
    }

    @Test
    void requireAllowed_nameWithSurroundingSpaces_returnsItTrimmed() {
        // setup
        stubTenantNamed("  Acme IT ");
        stubNameCheckAllows("Acme IT");

        // execution
        String allowed = installerMspName.requireAllowed();

        // verifications
        assertThat(allowed).isEqualTo("Acme IT");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            " ",
            "A",
            " A ",
            "Acme_IT",
            "Acme <b>IT</b>",
            "Acme\nIT",
            "Acme\tIT",
            "Acme/IT",
            "Acme IT;",
            "Aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    })
    void requireAllowed_nameOutsideTheSignupRule_throwsNotAvailable(String name) {
        // setup
        stubTenantNamed(name);

        // execution
        InstallerNotAvailableException ex = assertThrows(InstallerNotAvailableException.class,
                () -> installerMspName.requireAllowed());

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_NOT_AVAILABLE);
    }

    @Test
    void requireAllowed_tenantRecordMissing_throwsNotAvailable() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.empty());

        // execution
        InstallerNotAvailableException ex = assertThrows(InstallerNotAvailableException.class,
                () -> installerMspName.requireAllowed());

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
    }

    @Test
    void requireAllowed_nameCheckRefuses_throwsNotAvailable() {
        // setup
        stubTenantNamed("Contoso Partners");
        stubNameCheckRefuses("Contoso Partners");

        // execution
        InstallerNotAvailableException ex = assertThrows(InstallerNotAvailableException.class,
                () -> installerMspName.requireAllowed());

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_NOT_AVAILABLE);
    }

    @Test
    void requireAllowed_nameCheckRefuses_logsTenantAndRuleWithoutTheName(CapturedOutput output) {
        // setup
        stubTenantNamed("Contoso Partners");
        stubNameCheckRefuses("Contoso Partners");

        // execution
        InstallerNotAvailableException ex = assertThrows(InstallerNotAvailableException.class,
                () -> installerMspName.requireAllowed());

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
        assertThat(output)
                .contains(TENANT_ID)
                .contains("BRAND_IN_SLUG")
                .contains("microsoft")
                .doesNotContain("Contoso");
    }

    @Test
    void requireAllowed_nameOutsideTheSignupRule_nameCheckNeverAsked() {
        // setup
        stubTenantNamed("Acme_IT");

        // execution
        InstallerNotAvailableException ex = assertThrows(InstallerNotAvailableException.class,
                () -> installerMspName.requireAllowed());

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
        verifyNoInteractions(installerNamePolicy, installerTenantSlug);
    }

    private void stubNameCheckAllows(String name) {
        when(installerTenantSlug.slug()).thenReturn(SLUG);
        when(installerNamePolicy.verdict(TENANT_ID, name, SLUG)).thenReturn(InstallerNameVerdict.allowed());
    }

    private void stubNameCheckRefuses(String name) {
        when(installerTenantSlug.slug()).thenReturn(SLUG);
        when(installerNamePolicy.verdict(TENANT_ID, name, SLUG))
                .thenReturn(InstallerNameVerdict.refused(InstallerNameRule.BRAND_IN_SLUG, "microsoft"));
    }

    private void stubTenantNamed(String name) {
        tenant.setName(name);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(tenant));
    }
}
