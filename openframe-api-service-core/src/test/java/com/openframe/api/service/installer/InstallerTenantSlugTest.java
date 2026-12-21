package com.openframe.api.service.installer;

import com.openframe.api.service.tenant.TenantDomainService;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerTenantSlugTest {

    @Mock
    private TenantDomainService tenantDomainService;

    @InjectMocks
    private InstallerTenantSlug installerTenantSlug;

    @ParameterizedTest
    @CsvSource({
            "acme-it.dev1.openframe.build, acme-it",
            "Acme.OpenFrame.ai, acme",
            "localhost, localhost",
            "'', ''",
            "'.openframe.ai', ''"
    })
    void slug_tenantDomain_isItsFirstLabelInLowerCase(String tenantDomain, String expectedSlug) {
        // setup
        when(tenantDomainService.getTenantDomain()).thenReturn(tenantDomain);

        // execution
        String slug = installerTenantSlug.slug();

        // verifications
        assertThat(slug).isEqualTo(expectedSlug);
    }
}
