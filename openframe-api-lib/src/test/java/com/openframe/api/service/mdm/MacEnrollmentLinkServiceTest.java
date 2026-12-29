package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.MacEnrollmentLink;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.audit.Audited;
import com.openframe.core.exception.InternalException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MacEnrollmentLinkServiceTest {

    private static final String USER_ID = "user-1";
    private static final String DOMAIN = "acme.example.com";
    private static final String SECRET = "s3cret";

    @Mock private TenantDomainService tenantDomainService;
    @Mock private FleetMdmClientProvider fleetMdmClientProvider;
    @Mock private FleetMdmClient fleet;

    @InjectMocks
    private MacEnrollmentLinkService service;

    @Test
    void revealMacEnrollmentLink_opensFleetsPageOnTheTenantsAddress() {
        // setup
        givenSecret(DOMAIN, SECRET);

        // execution
        MacEnrollmentLink link = service.revealMacEnrollmentLink(USER_ID);

        // verifications
        assertThat(link.getUrl()).isEqualTo("https://acme.example.com/mdm/enroll?enroll_secret=s3cret");
        assertThat(link.toString()).doesNotContain(SECRET);
    }

    @Test
    void revealMacEnrollmentLink_domainInAnotherCaseAndSecretWithUrlCharacters_staysAValidLink() {
        // setup
        givenSecret(" Acme.Example.com ", "a+b/c=d&e f");

        // execution
        MacEnrollmentLink link = service.revealMacEnrollmentLink(USER_ID);

        // verifications
        assertThat(link.getUrl()).isEqualTo("https://acme.example.com/mdm/enroll?enroll_secret=a%2Bb%2Fc%3Dd%26e+f");
    }

    @Test
    void revealMacEnrollmentLink_tenantWithoutDomain_failsWithoutReadingTheSecret() {
        // setup
        InternalException noDomain = new InternalException("Tenant domain is not available");
        when(tenantDomainService.getTenantDomain()).thenThrow(noDomain);

        // execution / verifications
        assertThatThrownBy(() -> service.revealMacEnrollmentLink(USER_ID)).isSameAs(noDomain);
        verifyNoInteractions(fleetMdmClientProvider);
    }

    @Test
    void revealMacEnrollmentLink_fleetFails_rethrows() {
        // setup
        FleetMdmApiException failure = new FleetMdmApiException("Failed to fetch enroll secret", 500, "");
        when(tenantDomainService.getTenantDomain()).thenReturn(DOMAIN);
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(fleet.getEnrollSecret()).thenThrow(failure);

        // execution / verifications
        assertThatThrownBy(() -> service.revealMacEnrollmentLink(USER_ID)).isSameAs(failure);
    }

    @Test
    void revealMacEnrollmentLink_isAuditedAsALinkView() throws Exception {
        // execution
        Audited audited = MacEnrollmentLinkService.class.getMethod("revealMacEnrollmentLink", String.class)
                .getAnnotation(Audited.class);

        // verifications
        assertThat(audited.action()).isEqualTo(AuditAction.MAC_ENROLLMENT_LINK_VIEW);
    }

    private void givenSecret(String domain, String secret) {
        when(tenantDomainService.getTenantDomain()).thenReturn(domain);
        when(fleetMdmClientProvider.client()).thenReturn(fleet);
        when(fleet.getEnrollSecret()).thenReturn(secret);
    }
}
