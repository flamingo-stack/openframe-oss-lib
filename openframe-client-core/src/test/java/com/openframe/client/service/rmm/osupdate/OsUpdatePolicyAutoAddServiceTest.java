package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSettingsRepository;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyChooser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdatePolicyAutoAddServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-new";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String OTHER_ORGANIZATION_ID = "org-2";
    private static final List<String> EVERY_ORGANIZATION = List.of();
    private static final String LAPTOPS_POLICY_ID = "policy-laptops";
    private static final Long LAPTOPS_POLICY_VERSION = 4L;
    private static final Instant CREATED_AT = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant CREATED_LATER = Instant.parse("2026-10-05T00:00:00Z");
    private static final Instant UPDATED_AT = Instant.parse("2026-10-02T08:30:00Z");

    @Mock private OsUpdateSettingsRepository osUpdateSettingsRepository;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Spy private OsUpdatePolicyChooser osUpdatePolicyChooser = new OsUpdatePolicyChooser();

    @InjectMocks private OsUpdatePolicyAutoAddService osUpdatePolicyAutoAddService;

    private DeviceOsState reportedState;
    private OsUpdatePolicy laptopsPolicy;

    @BeforeEach
    void setUp() {
        reportedState = deviceOsState(MACHINE_ID, OsProductType.WORKSTATION);
        laptopsPolicy = OsUpdatePolicy.builder()
                .id(LAPTOPS_POLICY_ID)
                .version(LAPTOPS_POLICY_VERSION)
                .tenantId(TENANT_ID)
                .name("Laptops")
                .osProductType(OsProductType.WORKSTATION)
                .organizationIds(EVERY_ORGANIZATION)
                .createdAt(CREATED_AT)
                .updatedAt(UPDATED_AT)
                .build();
    }

    @ParameterizedTest
    @MethodSource("settingsThatAddNewDevices")
    void addNewDevice_manageableWindowsDeviceAndAPolicyThatFits_itsStateNamesThatPolicy(
            Optional<OsUpdateSettings> osUpdateSettings) {
        // setup
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(osUpdateSettings);
        stubPoliciesOfWorkstations(laptopsPolicy);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        assertThat(reportedState.getOsUpdatePolicyId()).isEqualTo(LAPTOPS_POLICY_ID);
    }

    @Test
    void addNewDevice_policyThatFits_thePolicyIsNotSavedOrChanged() {
        // setup
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        stubPoliciesOfWorkstations(laptopsPolicy);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verify(osUpdatePolicyRepository).findByTenantIdAndOsProductType(TENANT_ID, OsProductType.WORKSTATION);
        verifyNoMoreInteractions(osUpdatePolicyRepository);
        assertThat(laptopsPolicy)
                .returns(LAPTOPS_POLICY_VERSION, OsUpdatePolicy::getVersion)
                .returns(UPDATED_AT, OsUpdatePolicy::getUpdatedAt);
    }

    @Test
    void addNewDevice_policyOfItsOrganizationAndOlderPolicyOfEveryOrganization_joinsThePolicyOfItsOrganization() {
        // setup
        OsUpdatePolicy policyOfItsOrganization = OsUpdatePolicy.builder()
                .id("policy-org")
                .tenantId(TENANT_ID)
                .name("Laptops of the organization")
                .osProductType(OsProductType.WORKSTATION)
                .organizationIds(List.of(OTHER_ORGANIZATION_ID, ORGANIZATION_ID))
                .createdAt(CREATED_LATER)
                .build();
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        stubPoliciesOfWorkstations(laptopsPolicy, policyOfItsOrganization);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        assertThat(reportedState.getOsUpdatePolicyId()).isEqualTo("policy-org");
    }

    @Test
    void addNewDevice_server_policiesOfServersAskedFor() {
        // setup
        DeviceOsState reportedServer = deviceOsState(MACHINE_ID, OsProductType.SERVER);
        OsUpdatePolicy serversPolicy = OsUpdatePolicy.builder()
                .id("policy-servers")
                .tenantId(TENANT_ID)
                .name("Servers")
                .osProductType(OsProductType.SERVER)
                .createdAt(CREATED_AT)
                .build();
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        when(osUpdatePolicyRepository.findByTenantIdAndOsProductType(TENANT_ID, OsProductType.SERVER))
                .thenReturn(List.of(serversPolicy));

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedServer);

        // verifications
        assertThat(reportedServer.getOsUpdatePolicyId()).isEqualTo("policy-servers");
    }

    @Test
    void addNewDevice_tenantSwitchedTheAutoAddOff_staysWithoutAPolicy() {
        // setup
        OsUpdateSettings switchedOff = OsUpdateSettings.builder().addNewDevicesAutomatically(false).build();
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(switchedOff));

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verifyNoInteractions(osUpdatePolicyRepository, osUpdatePolicyChooser);
        assertThat(reportedState.getOsUpdatePolicyId()).isNull();
    }

    @Test
    void addNewDevice_notAWindowsDevice_staysWithoutAPolicyAndNothingRead() {
        // setup
        reportedState.setPlatform(OsPlatform.MACOS);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verifyNoInteractions(osUpdateSettingsRepository, osUpdatePolicyRepository, osUpdatePolicyChooser);
    }

    @ParameterizedTest
    @NullSource
    @MethodSource("manageabilitiesOtherThanManageable")
    void addNewDevice_deviceNotReportedAsManageable_staysWithoutAPolicyAndNothingRead(
            OsUpdateManageability manageability) {
        // setup
        reportedState.setManageability(manageability);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verifyNoInteractions(osUpdateSettingsRepository, osUpdatePolicyRepository, osUpdatePolicyChooser);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = false)
    void addNewDevice_agentCannotInstallOsUpdates_staysWithoutAPolicyAndNothingRead(Boolean osUpdateInstall) {
        // setup
        reportedState.setOsUpdateInstall(osUpdateInstall);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        assertThat(reportedState.getOsUpdatePolicyId()).isNull();
        verifyNoInteractions(osUpdateSettingsRepository, osUpdatePolicyRepository, osUpdatePolicyChooser);
    }

    @Test
    void addNewDevice_productTypeNotReported_staysWithoutAPolicyAndNothingRead() {
        // setup
        reportedState.setOsProductType(null);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verifyNoInteractions(osUpdateSettingsRepository, osUpdatePolicyRepository, osUpdatePolicyChooser);
    }

    @Test
    void addNewDevice_noPolicyOfItsProductType_staysWithoutAPolicyAndNoPolicyIsMade() {
        // setup
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        stubPoliciesOfWorkstations();

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verify(osUpdatePolicyRepository).findByTenantIdAndOsProductType(TENANT_ID, OsProductType.WORKSTATION);
        verifyNoMoreInteractions(osUpdatePolicyRepository);
        assertThat(reportedState.getOsUpdatePolicyId()).isNull();
    }

    @Test
    void addNewDevice_policiesOfItsProductTypeTakeOnlyOtherOrganizations_staysWithoutAPolicy() {
        // setup
        laptopsPolicy.setOrganizationIds(List.of(OTHER_ORGANIZATION_ID));
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        stubPoliciesOfWorkstations(laptopsPolicy);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        assertThat(reportedState.getOsUpdatePolicyId()).isNull();
    }

    private static Stream<Optional<OsUpdateSettings>> settingsThatAddNewDevices() {
        OsUpdateSettings switchedOn = OsUpdateSettings.builder().addNewDevicesAutomatically(true).build();
        return Stream.of(Optional.empty(), Optional.of(switchedOn));
    }

    private static Stream<OsUpdateManageability> manageabilitiesOtherThanManageable() {
        OsUpdateManageability notManageable =
                OsUpdateManageability.builder().state(OsUpdateManageabilityState.NOT_MANAGEABLE).build();
        OsUpdateManageability stateNotReported = new OsUpdateManageability();
        return Stream.of(notManageable, stateNotReported);
    }

    private void stubPoliciesOfWorkstations(OsUpdatePolicy... policiesOfWorkstations) {
        when(osUpdatePolicyRepository.findByTenantIdAndOsProductType(TENANT_ID, OsProductType.WORKSTATION))
                .thenReturn(List.of(policiesOfWorkstations));
    }

    private static DeviceOsState deviceOsState(String machineId, OsProductType osProductType) {
        OsUpdateManageability manageable =
                OsUpdateManageability.builder().state(OsUpdateManageabilityState.MANAGEABLE).build();
        return DeviceOsState.builder()
                .tenantId(TENANT_ID)
                .machineId(machineId)
                .organizationId(ORGANIZATION_ID)
                .platform(OsPlatform.WINDOWS)
                .osProductType(osProductType)
                .manageability(manageable)
                .osUpdateInstall(true)
                .build();
    }
}
