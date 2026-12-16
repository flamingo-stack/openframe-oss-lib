package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerNotAvailableException;
import com.openframe.core.exception.ErrorCode;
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

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerMspNameTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MESSAGE = "Installer files are not available for this account. Contact support.";

    @Mock
    private TenantIdProvider tenantIdProvider;
    @Mock
    private TenantRepository tenantRepository;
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

        // execution
        String allowed = installerMspName.requireAllowed();

        // verifications
        assertThat(allowed).isEqualTo(name);
    }

    @Test
    void requireAllowed_nameWithSurroundingSpaces_returnsItTrimmed() {
        // setup
        stubTenantNamed("  Acme IT ");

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

    private void stubTenantNamed(String name) {
        tenant.setName(name);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(tenantRepository.findById(TENANT_ID)).thenReturn(Optional.of(tenant));
    }
}
