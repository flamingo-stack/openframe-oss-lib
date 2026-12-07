package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateSettings;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSettingsRepository;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyChooser;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyDeviceGrouper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdatePolicyAutoAddServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-new";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String LAPTOPS_POLICY_ID = "policy-laptops";
    private static final Long LAPTOPS_POLICY_VERSION = 4L;
    private static final Instant CREATED_AT = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant UPDATED_AT = Instant.parse("2026-10-02T08:30:00Z");
    private static final String POLICY_CHANGED_MEANWHILE = "policy changed meanwhile";

    @Mock private OsUpdateSettingsRepository osUpdateSettingsRepository;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Spy private OsUpdatePolicyDeviceGrouper osUpdatePolicyDeviceGrouper = new OsUpdatePolicyDeviceGrouper();
    @Spy private OsUpdatePolicyChooser osUpdatePolicyChooser = new OsUpdatePolicyChooser();

    @InjectMocks private OsUpdatePolicyAutoAddService osUpdatePolicyAutoAddService;

    private DeviceOsState reportedState;
    private OsUpdatePolicy laptopsPolicy;
    private OsUpdatePolicy serversPolicy;
    private List<DeviceOsState> tenantDeviceOsStates;

    @BeforeEach
    void setUp() {
        reportedState = deviceOsState(MACHINE_ID, OsProductType.WORKSTATION);
        laptopsPolicy = OsUpdatePolicy.builder()
                .id(LAPTOPS_POLICY_ID)
                .version(LAPTOPS_POLICY_VERSION)
                .tenantId(TENANT_ID)
                .name("Laptops")
                .machineIds(List.of("machine-laptop"))
                .createdAt(CREATED_AT)
                .updatedAt(UPDATED_AT)
                .build();
        serversPolicy = OsUpdatePolicy.builder()
                .id("policy-servers")
                .tenantId(TENANT_ID)
                .name("Servers")
                .machineIds(List.of("machine-server"))
                .createdAt(CREATED_AT)
                .build();
        tenantDeviceOsStates = List.of(
                deviceOsState("machine-laptop", OsProductType.WORKSTATION),
                deviceOsState("machine-server", OsProductType.SERVER));
    }

    @ParameterizedTest
    @MethodSource("settingsThatAddNewDevices")
    void addNewDevice_manageableWindowsDeviceAndAPolicyNamingDevicesOfItsKind_joinsThatPolicy(
            Optional<OsUpdateSettings> osUpdateSettings) {
        // setup
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(osUpdateSettings);
        stubPoliciesAndDevicesOfTheTenant();

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        Instant now = Instant.now();
        verify(osUpdatePolicyRepository).save(laptopsPolicy);
        assertThat(laptopsPolicy)
                .returns(LAPTOPS_POLICY_ID, OsUpdatePolicy::getId)
                .returns(LAPTOPS_POLICY_VERSION, OsUpdatePolicy::getVersion)
                .returns(CREATED_AT, OsUpdatePolicy::getCreatedAt)
                .returns(List.of("machine-laptop", MACHINE_ID), OsUpdatePolicy::getMachineIds);
        assertThat(laptopsPolicy.getUpdatedAt()).isCloseTo(now, within(1, ChronoUnit.MINUTES));
        assertThat(serversPolicy.getMachineIds()).containsExactly("machine-server");
    }

    @Test
    void addNewDevice_tenantSwitchedTheAutoAddOff_staysWithoutAPolicy() {
        // setup
        OsUpdateSettings switchedOff = OsUpdateSettings.builder().addNewDevicesAutomatically(false).build();
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.of(switchedOff));

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verifyNoInteractions(osUpdatePolicyRepository, deviceOsStateRepository);
    }

    @Test
    void addNewDevice_notAWindowsDevice_staysWithoutAPolicy() {
        // setup
        reportedState.setPlatform(OsPlatform.MACOS);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verifyNoInteractions(osUpdatePolicyRepository, deviceOsStateRepository);
    }

    @ParameterizedTest
    @NullSource
    @MethodSource("manageabilitiesOtherThanManageable")
    void addNewDevice_deviceNotReportedAsManageable_staysWithoutAPolicy(OsUpdateManageability manageability) {
        // setup
        reportedState.setManageability(manageability);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verifyNoInteractions(osUpdatePolicyRepository, deviceOsStateRepository);
    }

    @Test
    void addNewDevice_tenantWithoutAPolicy_staysWithoutAPolicyAndNoPolicyIsMade() {
        // setup
        List<OsUpdatePolicy> noPolicy = List.of();
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID)).thenReturn(noPolicy);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verify(osUpdatePolicyRepository).findByTenantIdOrderByCreatedAtAsc(TENANT_ID);
        verifyNoMoreInteractions(osUpdatePolicyRepository);
        verifyNoInteractions(deviceOsStateRepository);
    }

    @Test
    void addNewDevice_deviceAPolicyAlreadyNames_noPolicyChanged() {
        // setup
        serversPolicy.setMachineIds(List.of("machine-server", MACHINE_ID));
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, serversPolicy));

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verify(osUpdatePolicyRepository).findByTenantIdOrderByCreatedAtAsc(TENANT_ID);
        verifyNoMoreInteractions(osUpdatePolicyRepository);
        verifyNoInteractions(deviceOsStateRepository);
    }

    @Test
    void addNewDevice_noPolicyNamesADeviceOfItsProductType_staysWithoutAPolicyAndNoPolicyIsMade() {
        // setup
        List<OsUpdatePolicy> onlyThePolicyOfServers = List.of(serversPolicy);
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID)).thenReturn(onlyThePolicyOfServers);
        when(deviceOsStateRepository.findPlacementFieldsByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS))
                .thenReturn(tenantDeviceOsStates);

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verify(osUpdatePolicyRepository).findByTenantIdOrderByCreatedAtAsc(TENANT_ID);
        verifyNoMoreInteractions(osUpdatePolicyRepository);
    }

    @Test
    void addNewDevice_productTypeNotReported_staysWithoutAPolicy() {
        // setup
        reportedState.setOsProductType(null);
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        stubPoliciesAndDevicesOfTheTenant();

        // execution
        osUpdatePolicyAutoAddService.addNewDevice(reportedState);

        // verifications
        verify(osUpdatePolicyRepository).findByTenantIdOrderByCreatedAtAsc(TENANT_ID);
        verifyNoMoreInteractions(osUpdatePolicyRepository);
    }

    @Test
    void addNewDevice_policyChangedByAnotherSaveMeanwhile_failurePropagates() {
        // setup
        when(osUpdateSettingsRepository.findByTenantId(TENANT_ID)).thenReturn(Optional.empty());
        stubPoliciesAndDevicesOfTheTenant();
        when(osUpdatePolicyRepository.save(laptopsPolicy))
                .thenThrow(new OptimisticLockingFailureException(POLICY_CHANGED_MEANWHILE));

        // execution
        OptimisticLockingFailureException ex = assertThrows(OptimisticLockingFailureException.class,
                () -> osUpdatePolicyAutoAddService.addNewDevice(reportedState));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(POLICY_CHANGED_MEANWHILE);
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

    private void stubPoliciesAndDevicesOfTheTenant() {
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, serversPolicy));
        when(deviceOsStateRepository.findPlacementFieldsByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS))
                .thenReturn(tenantDeviceOsStates);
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
                .build();
    }
}
