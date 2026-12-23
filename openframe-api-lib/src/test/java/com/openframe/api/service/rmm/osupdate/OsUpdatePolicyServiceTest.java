package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesCriteria;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAssignableDevicesScope;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceChange;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPreviewResponse;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.api.exception.OsUpdatePolicyNotFoundException;
import com.openframe.api.mapper.OsUpdatePolicyResponseMapper;
import com.openframe.api.mapper.OsUpdatePolicyTurnOnResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSeverity;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.nats.osupdate.OsUpdatePolicyStateService;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilterOption;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyFilterInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyFilters;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OsUpdatePolicyServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final Instant CREATED_AT = Instant.parse("2026-10-01T00:00:00Z");
    private static final String ORGANIZATION_ID = "org-1";
    private static final String OTHER_ORGANIZATION_ID = "org-2";
    private static final List<String> EVERY_ORGANIZATION = List.of();
    private static final OsUpdateIncidentSettings NO_INCIDENT_DEFAULTS = null;
    private static final String NEW_POLICY_ID = "policy-new";
    private static final String DEVICE_CHANGED_MEANWHILE = "A device changed meanwhile: ask again";
    private static final OsUpdatePolicyAssignableDevicesScope NO_POLICY_ONLY =
            OsUpdatePolicyAssignableDevicesScope.builder().build();
    private static final OsUpdatePolicyAllAssignableDevicesCriteria EVERY_ASSIGNABLE_DEVICE =
            OsUpdatePolicyAllAssignableDevicesCriteria.builder().build();

    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private OsUpdatePolicyValidator osUpdatePolicyValidator;
    @Mock private OsUpdatePolicyDeviceChecker osUpdatePolicyDeviceChecker;
    @Mock private DeviceService deviceService;
    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsUpdatePolicyTurnOnPlanner osUpdatePolicyTurnOnPlanner;
    @Mock private OsUpdatePolicyTurnOnResponseMapper osUpdatePolicyTurnOnResponseMapper;
    @Mock private OsUpdatePolicyDeviceAssigner osUpdatePolicyDeviceAssigner;
    @Mock private OsUpdateSettingsService osUpdateSettingsService;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private OsUpdateDeliveryRefresher osUpdateDeliveryRefresher;
    @Mock private OsUpdatePolicyStateService osUpdatePolicyStateService;
    @Captor private ArgumentCaptor<OsUpdatePolicy> savedOsUpdatePolicy;

    private OsUpdatePolicyService osUpdatePolicyService;
    private OsUpdatePolicy laptopsPolicy;
    private OsUpdatePolicy kiosksPolicy;
    private OsUpdatePolicyInput osUpdatePolicyInput;
    private OsUpdatePolicy newPolicy;
    private DeviceOsState deviceOfTheOrganization;
    private List<DeviceOsState> tenantDeviceOsStates;
    // What the tenant stores: machine-1 of the Kiosks policy, machine-2 of the Laptops policy, machine-3 to
    // machine-8 of no policy.
    private List<DeviceOsState> storedDeviceOsStates;

    @BeforeEach
    void setUp() {
        osUpdatePolicyService = new OsUpdatePolicyService(tenantIdProvider, osUpdatePolicyRepository,
                osUpdatePolicyValidator, osUpdatePolicyDeviceChecker, new OsUpdatePolicyResponseMapper(), deviceService,
                deviceOsStateRepository, osUpdatePolicyTurnOnPlanner, osUpdatePolicyTurnOnResponseMapper,
                osUpdatePolicyDeviceAssigner, osUpdateSettingsService, new OsUpdateResponseMapper(),
                organizationRepository, osUpdateDeliveryRefresher, osUpdatePolicyStateService);
        laptopsPolicy = policy("policy-laptops", "Laptops");
        kiosksPolicy = policy("policy-kiosks", "Kiosks");
        storedDeviceOsStates = new ArrayList<>(List.of(
                deviceOsStateOfAPolicy("machine-1", "policy-kiosks"),
                deviceOsStateOfAPolicy("machine-2", "policy-laptops"),
                deviceOsState("machine-3", OsPlatform.WINDOWS), deviceOsState("machine-4", OsPlatform.WINDOWS),
                deviceOsState("machine-5", OsPlatform.WINDOWS), deviceOsState("machine-6", OsPlatform.WINDOWS),
                deviceOsState("machine-7", OsPlatform.WINDOWS), deviceOsState("machine-8", OsPlatform.WINDOWS)));
        osUpdatePolicyInput = OsUpdatePolicyInput.builder()
                .name("Servers")
                .machineIds(List.of("machine-3", "machine-4"))
                .build();
        newPolicy = OsUpdatePolicy.builder().name("Servers").enabled(true).build();
        deviceOfTheOrganization =
                DeviceOsState.builder().machineId("machine-5").organizationId(ORGANIZATION_ID).build();
        DeviceOsState deviceOfAnotherOrganization =
                DeviceOsState.builder().machineId("machine-6").organizationId(OTHER_ORGANIZATION_ID).build();
        DeviceOsState deviceInNoOrganization = DeviceOsState.builder().machineId("machine-7").build();
        tenantDeviceOsStates = List.of(deviceOfTheOrganization, deviceOfAnotherOrganization, deviceInNoOrganization);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy));
        when(osUpdatePolicyRepository.findByTenantIdAndId(TENANT_ID, "policy-kiosks"))
                .thenReturn(Optional.of(kiosksPolicy));
        when(osUpdatePolicyRepository.save(any()))
                .thenAnswer(invocation -> storedWithAnId(invocation.getArgument(0)));
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(eq(TENANT_ID), any()))
                .thenAnswer(invocation -> storedDeviceOsStatesOfMachines(invocation.getArgument(1)));
        when(deviceOsStateRepository.findByTenantIdAndOsUpdatePolicyIdIn(eq(TENANT_ID), any()))
                .thenAnswer(invocation -> storedDeviceOsStatesOfPolicies(invocation.getArgument(1)));
    }

    @Test
    void createPolicy_validInput_savesItForTheTenant() {
        // execution
        OsUpdatePolicyResponse created = osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null);

        // verifications
        OsUpdatePolicyValidationContext expectedValidationContext = expectedValidationContext()
                .otherOsUpdatePolicies(List.of(laptopsPolicy, kiosksPolicy))
                .addedMachineIds(List.of("machine-3", "machine-4"))
                .addedDeviceOsStates(List.of(storedDeviceOsState("machine-3"), storedDeviceOsState("machine-4")))
                .build();
        verify(osUpdatePolicyValidator).validate(expectedValidationContext);
        verify(osUpdatePolicyRepository).save(savedOsUpdatePolicy.capture());
        assertThat(savedOsUpdatePolicy.getValue().getTenantId()).isEqualTo(TENANT_ID);
        assertThat(savedOsUpdatePolicy.getValue().getCreatedAt()).isNotNull()
                .isEqualTo(savedOsUpdatePolicy.getValue().getUpdatedAt());
        assertThat(created.getName()).isEqualTo("Servers");
        assertThat(created.getMachineIds()).containsExactly("machine-3", "machine-4");
    }

    @Test
    void createPolicy_validInput_itsDevicesAssignedAfterThePolicyIsSaved() {
        // execution
        osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null);

        // verifications
        InOrder policyThenDevices = inOrder(osUpdatePolicyRepository, osUpdatePolicyDeviceAssigner);
        policyThenDevices.verify(osUpdatePolicyRepository).save(any());
        policyThenDevices.verify(osUpdatePolicyDeviceAssigner)
                .replaceDevices(NEW_POLICY_ID, List.of("machine-3", "machine-4"), List.of());
    }

    @Test
    void createPolicy_devicesRefused_conflictPropagates() {
        // setup
        doThrow(new OsUpdatePolicyConflictException(DEVICE_CHANGED_MEANWHILE))
                .when(osUpdatePolicyDeviceAssigner)
                .replaceDevices(NEW_POLICY_ID, List.of("machine-3", "machine-4"), List.of());

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(DEVICE_CHANGED_MEANWHILE);
    }

    @Test
    void createPolicy_inputWithEverySetting_storesThem() {
        // setup
        OsUpdateInstallWindow installWindow = OsUpdateInstallWindow.builder()
                .daysOfWeek(List.of(DayOfWeek.SATURDAY)).fromTime("22:00").toTime("06:00").build();
        osUpdatePolicyInput.setEnabled(true);
        osUpdatePolicyInput.setRestartDeadlineSeconds(86_400L);
        osUpdatePolicyInput.setRestartCountdownSeconds(300);
        osUpdatePolicyInput.setInstallWindow(installWindow);
        osUpdatePolicyInput.setDaysAfterRelease(7);
        OsUpdateIncidentSettings incidentSettings = OsUpdateIncidentSettings.builder()
                .createIncident(true).severity(OsUpdateIncidentSeverity.HIGH).createTicket(true).build();
        osUpdatePolicyInput.setIncidentSettings(incidentSettings);

        // execution
        OsUpdatePolicyResponse created = osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null);

        // verifications
        verify(osUpdatePolicyRepository).save(savedOsUpdatePolicy.capture());
        OsUpdatePolicy saved = savedOsUpdatePolicy.getValue();
        assertThat(saved.isEnabled()).isTrue();
        assertThat(saved.getRestartDeadlineSeconds()).isEqualTo(86_400L);
        assertThat(saved.getRestartCountdownSeconds()).isEqualTo(300);
        assertThat(saved.getInstallWindow()).isEqualTo(installWindow);
        assertThat(saved.getDaysAfterRelease()).isEqualTo(7);
        assertThat(saved.getIncidentSettings()).isEqualTo(incidentSettings);
        assertThat(created.getIncidentSettings()).isEqualTo(incidentSettings);
        assertThat(created.isEnabled()).isTrue();
        assertThat(created.getInstallWindow()).isEqualTo(installWindow);
    }

    @Test
    void createPolicy_countdownWithoutADeadline_countdownNotKept() {
        // setup
        osUpdatePolicyInput.setRestartCountdownSeconds(300);

        // execution
        osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null);

        // verifications
        verify(osUpdatePolicyRepository).save(savedOsUpdatePolicy.capture());
        assertThat(savedOsUpdatePolicy.getValue().getRestartDeadlineSeconds()).isNull();
        assertThat(savedOsUpdatePolicy.getValue().getRestartCountdownSeconds()).isNull();
    }

    @Test
    void createPolicy_validInput_everyDeviceChecked() {
        // setup
        List<Machine> machines = List.of(new Machine());
        List<DeviceOsState> deviceOsStates = List.of(new DeviceOsState());
        when(deviceService.findByMachineIds(List.of("machine-3", "machine-4"))).thenReturn(machines);
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(TENANT_ID, List.of("machine-3", "machine-4")))
                .thenReturn(deviceOsStates);

        // execution
        osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null);

        // verifications
        OsUpdatePolicyValidationContext expectedValidationContext = expectedValidationContext()
                .otherOsUpdatePolicies(List.of(laptopsPolicy, kiosksPolicy))
                .addedMachineIds(List.of("machine-3", "machine-4"))
                .addedMachines(machines)
                .addedDeviceOsStates(deviceOsStates)
                .build();
        verify(osUpdatePolicyValidator).validate(expectedValidationContext);
    }

    @Test
    void createPolicy_inputWithoutADeviceList_validatedWithNoDeviceAdded() {
        // setup
        osUpdatePolicyInput.setMachineIds(null);

        // execution
        osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null);

        // verifications
        OsUpdatePolicyValidationContext expectedValidationContext = expectedValidationContext()
                .otherOsUpdatePolicies(List.of(laptopsPolicy, kiosksPolicy))
                .build();
        verify(osUpdatePolicyValidator).validate(expectedValidationContext);
        verify(deviceService, never()).findByMachineIds(any());
    }

    @Test
    void updatePolicy_otherDevicesInTheInput_theDevicesItNamesReplacedWithThem() {
        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, null);

        // verifications
        verify(osUpdatePolicyDeviceAssigner)
                .replaceDevices("policy-kiosks", List.of("machine-3", "machine-4"), List.of("machine-1"));
    }

    @Test
    void updatePolicy_noDevicesInTheInput_theDevicesItNamesKept() {
        // setup
        osUpdatePolicyInput.setMachineIds(null);

        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, null);

        // verifications
        verify(osUpdatePolicyDeviceAssigner)
                .replaceDevices("policy-kiosks", List.of("machine-1"), List.of("machine-1"));
        assertThat(updated.getMachineIds()).containsExactly("machine-1");
    }

    @Test
    void updatePolicy_theDevicesItNamesAlready_returnedWithThem() {
        // setup
        osUpdatePolicyInput.setMachineIds(List.of("machine-1"));

        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, null);

        // verifications
        verify(osUpdatePolicyDeviceAssigner)
                .replaceDevices("policy-kiosks", List.of("machine-1"), List.of("machine-1"));
        assertThat(updated.getMachineIds()).containsExactly("machine-1");
    }

    @Test
    void updatePolicy_devicesKeptAndAdded_onlyTheAddedChecked() {
        // setup
        osUpdatePolicyInput.setMachineIds(List.of("machine-1", "machine-5"));
        List<Machine> machines = List.of(new Machine());
        List<DeviceOsState> deviceOsStates = List.of(new DeviceOsState());
        when(deviceService.findByMachineIds(List.of("machine-5"))).thenReturn(machines);
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(TENANT_ID, List.of("machine-5")))
                .thenReturn(deviceOsStates);

        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, null);

        // verifications
        OsUpdatePolicyValidationContext expectedValidationContext = expectedValidationContext()
                .otherOsUpdatePolicies(List.of(laptopsPolicy))
                .addedMachineIds(List.of("machine-5"))
                .addedMachines(machines)
                .addedDeviceOsStates(deviceOsStates)
                .build();
        verify(osUpdatePolicyValidator).validate(expectedValidationContext);
    }

    @Test
    void updatePolicy_noDeviceAdded_devicesNotRead() {
        // setup
        osUpdatePolicyInput.setMachineIds(List.of("machine-1"));

        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, null);

        // verifications
        verify(deviceService, never()).findByMachineIds(any());
        verify(deviceOsStateRepository, never()).findByTenantIdAndMachineIdIn(any(), any());
        OsUpdatePolicyValidationContext expectedValidationContext = expectedValidationContext()
                .otherOsUpdatePolicies(List.of(laptopsPolicy))
                .build();
        verify(osUpdatePolicyValidator).validate(expectedValidationContext);
    }

    @Test
    void updatePolicy_deviceChange_storedDevicesWithTheAddedOnesAndWithoutTheRemovedOnes() {
        // setup
        storedDeviceOsStates.set(2, deviceOsStateOfAPolicy("machine-3", "policy-kiosks"));
        OsUpdatePolicyDeviceChange osUpdatePolicyDeviceChange = OsUpdatePolicyDeviceChange.builder()
                .addMachineIds(List.of("machine-5", "machine-1"))
                .removeMachineIds(List.of("machine-3"))
                .build();

        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput,
                osUpdatePolicyDeviceChange, null);

        // verifications
        verify(osUpdatePolicyValidator).verifyDevicesToRemove(List.of("machine-3"), List.of("machine-1", "machine-3"));
        verify(osUpdatePolicyDeviceAssigner).replaceDevices("policy-kiosks", List.of("machine-1", "machine-5"),
                List.of("machine-1", "machine-3"));
        assertThat(updated.getMachineIds()).containsExactly("machine-1", "machine-5");
    }

    @Test
    void updatePolicy_emptyDeviceChange_theDevicesItNamesKeptAndTheInputDevicesNotRead() {
        // setup
        OsUpdatePolicyDeviceChange osUpdatePolicyDeviceChange = OsUpdatePolicyDeviceChange.builder().build();

        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, osUpdatePolicyDeviceChange, null);

        // verifications
        verify(osUpdatePolicyDeviceAssigner)
                .replaceDevices("policy-kiosks", List.of("machine-1"), List.of("machine-1"));
    }

    @Test
    void updatePolicy_removedDeviceRefused_nothingSaved() {
        // setup
        OsUpdatePolicyDeviceChange osUpdatePolicyDeviceChange = OsUpdatePolicyDeviceChange.builder()
                .removeMachineIds(List.of("machine-9"))
                .build();
        ValidationException refused = new ValidationException("not named", List.of());
        doThrow(refused).when(osUpdatePolicyValidator)
                .verifyDevicesToRemove(List.of("machine-9"), List.of("machine-1"));

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput,
                osUpdatePolicyDeviceChange, null)).isSameAs(refused);
        verify(osUpdatePolicyRepository, never()).save(any());
        verifyNoInteractions(osUpdatePolicyDeviceAssigner);
    }

    @Test
    void addDevices_devicesItNamesAndNewOnes_onlyTheNewOnesCheckedAndAssignedAndThePolicyIsNotSaved() {
        // setup
        List<Machine> machines = List.of(new Machine());
        List<DeviceOsState> deviceOsStates = List.of(new DeviceOsState());
        when(deviceService.findByMachineIds(List.of("machine-5"))).thenReturn(machines);
        when(deviceOsStateRepository.findByTenantIdAndMachineIdIn(TENANT_ID, List.of("machine-5")))
                .thenReturn(deviceOsStates);

        // execution
        osUpdatePolicyService.addDevices("policy-kiosks", List.of("machine-1", "machine-5"));

        // verifications
        OsUpdatePolicyValidationContext expectedValidationContext = OsUpdatePolicyValidationContext.builder()
                .otherOsUpdatePolicies(List.of(laptopsPolicy))
                .addedMachineIds(List.of("machine-5"))
                .addedMachines(machines)
                .addedDeviceOsStates(deviceOsStates)
                .build();
        verify(osUpdatePolicyValidator).verifyAddedDevices(expectedValidationContext);
        verify(osUpdatePolicyValidator, never()).validate(any());
        verify(osUpdatePolicyDeviceAssigner).assignDevices("policy-kiosks", List.of("machine-5"));
        verify(osUpdatePolicyRepository, never()).save(any());
    }

    @Test
    void updatePolicy_turnedOff_theInstallsItOrderedOnItsDevicesWithdrawn() {
        // setup
        OsUpdatePolicyInput turnedOff = osUpdatePolicyInput.toBuilder().enabled(false).build();

        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", turnedOff, null);

        // verifications
        verify(osUpdateDeliveryRefresher)
                .withdrawOfPolicy(List.of("machine-3", "machine-4"), "the policy is turned off");
    }

    @ParameterizedTest
    @CsvSource({"true, false", "false, true"})
    void updatePolicy_turnedOffOrOn_policyStateSentToTheStoredDevicesAfterTheSave(
            boolean storedEnabled, boolean enabled) {
        // setup
        kiosksPolicy.setEnabled(storedEnabled);
        OsUpdatePolicyInput turned = osUpdatePolicyInput.toBuilder().enabled(enabled).build();
        InOrder saveThenSend = inOrder(osUpdatePolicyRepository, osUpdatePolicyStateService);

        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", turned, null);

        // verifications
        saveThenSend.verify(osUpdatePolicyRepository).save(kiosksPolicy);
        saveThenSend.verify(osUpdatePolicyStateService).sendToDevices(List.of("machine-1"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void updatePolicy_enabledStaysAsItIs_noPolicyStateSent(boolean enabled) {
        // setup
        kiosksPolicy.setEnabled(enabled);
        OsUpdatePolicyInput sameEnabled = osUpdatePolicyInput.toBuilder().enabled(enabled).build();

        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", sameEnabled, null);

        // verifications
        verifyNoInteractions(osUpdatePolicyStateService);
    }

    @Test
    void updatePolicy_turnedOn_noInstallWithdrawn() {
        // setup
        OsUpdatePolicyInput turnedOn = osUpdatePolicyInput.toBuilder().enabled(true).build();

        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", turnedOn, null);

        // verifications
        verifyNoInteractions(osUpdateDeliveryRefresher);
    }

    @Test
    void updatePolicy_moveDevicesWithAllAssignableDevices_devicesOfOtherPoliciesAddedAndMoved() {
        // setup
        List<String> movableMachineIds = List.of("machine-2", "machine-3");
        when(osUpdatePolicyDeviceChecker.selectAssignableOrMovableMachineIds(any(), eq("policy-kiosks")))
                .thenReturn(movableMachineIds);
        when(deviceService.findDeviceIdsAmong(movableMachineIds, null, null)).thenReturn(movableMachineIds);
        OsUpdatePolicyInput moving =
                osUpdatePolicyInput.toBuilder().machineIds(List.of("machine-1")).moveDevices(true).build();

        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", moving, EVERY_ASSIGNABLE_DEVICE);

        // verifications
        verify(osUpdatePolicyDeviceAssigner).replaceAndMoveDevices(
                "policy-kiosks", List.of("machine-1", "machine-2", "machine-3"), List.of("machine-1"));
    }

    @Test
    void findPoliciesOfDevices_devicesOfPoliciesAndOfNone_thePolicyByDeviceAndNoEntryForTheOneOfNone() {
        // setup
        List<String> machineIds = List.of("machine-1", "machine-2", "machine-3");

        // execution
        Map<String, OsUpdatePolicyResponse> found = osUpdatePolicyService.findPoliciesOfDevices(machineIds);

        // verifications
        assertThat(found).containsOnlyKeys("machine-1", "machine-2");
        assertThat(found.get("machine-1").getName()).isEqualTo("Kiosks");
        assertThat(found.get("machine-2").getName()).isEqualTo("Laptops");
    }

    @Test
    void addDevices_newDevice_returnedWithTheDevicesItNamesAndTheSettingsItHas() {
        // setup
        kiosksPolicy.setEnabled(true);
        doAnswer(invocation -> storeThePolicyOfDevices(invocation.getArgument(0), invocation.getArgument(1)))
                .when(osUpdatePolicyDeviceAssigner).assignDevices(any(), any());

        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.addDevices("policy-kiosks", List.of("machine-5"));

        // verifications
        assertThat(updated.getMachineIds()).containsExactly("machine-1", "machine-5");
        assertThat(updated.isEnabled()).isTrue();
    }

    @Test
    void addDevices_onlyDevicesItNamesAlready_noDeviceReadOrAssigned() {
        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.addDevices("policy-kiosks", List.of("machine-1"));

        // verifications
        verify(deviceService, never()).findByMachineIds(any());
        verify(deviceOsStateRepository, never()).findByTenantIdAndMachineIdIn(any(), any());
        verify(osUpdatePolicyDeviceAssigner).assignDevices("policy-kiosks", List.of());
        assertThat(updated.getMachineIds()).containsExactly("machine-1");
    }

    @Test
    void addDevices_refusedByTheValidator_nothingAssigned() {
        // setup
        OsUpdatePolicyConflictException refused = new OsUpdatePolicyConflictException("named by Laptops");
        doThrow(refused).when(osUpdatePolicyValidator).verifyAddedDevices(any());

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.addDevices("policy-kiosks", List.of("machine-2")))
                .isSameAs(refused);
        verifyNoInteractions(osUpdatePolicyDeviceAssigner);
    }

    @Test
    void addDevices_unknownId_throwsNotFound() {
        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.addDevices("policy-unknown", List.of("machine-5")))
                .isInstanceOf(OsUpdatePolicyNotFoundException.class);
        verifyNoInteractions(osUpdatePolicyDeviceAssigner);
    }

    @Test
    void removeDevices_devices_releasedAndThePolicyIsNotSaved() {
        // execution
        osUpdatePolicyService.removeDevices("policy-kiosks", List.of("machine-1", "machine-9"));

        // verifications
        verify(osUpdatePolicyDeviceAssigner).releaseDevices("policy-kiosks", List.of("machine-1", "machine-9"));
        verify(osUpdatePolicyRepository, never()).save(any());
        verifyNoInteractions(osUpdatePolicyValidator);
    }

    @Test
    void removeDevices_unknownId_throwsNotFound() {
        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.removeDevices("policy-unknown", List.of("machine-1")))
                .isInstanceOf(OsUpdatePolicyNotFoundException.class);
        verifyNoInteractions(osUpdatePolicyDeviceAssigner);
    }

    @Test
    void queryAssignableDevices_devicesTheRuleSelects_listedAmongThemWithTheFilterPagingSearchAndSortAsked() {
        // setup
        List<String> assignableMachineIds = List.of("machine-7", "machine-8");
        stubAssignableMachineIds(assignableMachineIds);
        DeviceFilterCriteria deviceFilterCriteria = DeviceFilterCriteria.builder().organizationIds(List.of("org-1")).build();
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(20).build();
        SortInput sortInput = new SortInput();
        CountedGenericQueryResult<Machine> devices = CountedGenericQueryResult.<Machine>builder().build();
        when(deviceService.queryDevicesAmong(
                assignableMachineIds, deviceFilterCriteria, cursorPaginationCriteria, "host", sortInput))
                .thenReturn(devices);

        // execution
        CountedGenericQueryResult<Machine> assignableDevices = osUpdatePolicyService.queryAssignableDevices(NO_POLICY_ONLY, 
                deviceFilterCriteria, cursorPaginationCriteria, "host", sortInput);

        // verifications
        assertThat(assignableDevices).isSameAs(devices);
    }

    @Test
    void getAssignableDeviceFilters_devicesTheRuleSelects_optionsCountedAmongThemWithTheFilterAndSearchAsked() {
        // setup
        List<String> assignableMachineIds = List.of("machine-7", "machine-8");
        stubAssignableMachineIds(assignableMachineIds);
        DeviceFilterCriteria deviceFilterCriteria = DeviceFilterCriteria.builder().organizationIds(List.of("org-1")).build();
        DeviceFilters deviceFilters = DeviceFilters.builder().filteredCount(2).build();
        when(deviceService.getDeviceFiltersAmong(assignableMachineIds, deviceFilterCriteria, "host"))
                .thenReturn(deviceFilters);

        // execution
        DeviceFilters assignableDeviceFilters =
                osUpdatePolicyService.getAssignableDeviceFilters(NO_POLICY_ONLY, deviceFilterCriteria, "host");

        // verifications
        assertThat(assignableDeviceFilters).isSameAs(deviceFilters);
    }

    @Test
    void createPolicy_allAssignableDevices_theAssignableDevicesThatMatchJoinTheGivenOnesEachOnce() {
        // setup
        List<String> assignableMachineIds = List.of("machine-4", "machine-7", "machine-8");
        stubAssignableMachineIds(assignableMachineIds);
        DeviceFilterCriteria deviceFilterCriteria = DeviceFilterCriteria.builder().organizationIds(List.of("org-1")).build();
        OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria =
                OsUpdatePolicyAllAssignableDevicesCriteria.builder()
                        .deviceFilterCriteria(deviceFilterCriteria).search("host")
                        .build();
        when(deviceService.findDeviceIdsAmong(assignableMachineIds, deviceFilterCriteria, "host"))
                .thenReturn(List.of("machine-4", "machine-7"));

        // execution
        OsUpdatePolicyResponse created = osUpdatePolicyService.createPolicy(osUpdatePolicyInput, osUpdatePolicyAllAssignableDevicesCriteria);

        // verifications
        verify(osUpdatePolicyDeviceAssigner)
                .replaceDevices(NEW_POLICY_ID, List.of("machine-3", "machine-4", "machine-7"), List.of());
        assertThat(created.getMachineIds()).containsExactly("machine-3", "machine-4", "machine-7");
        assertThat(created.getDeviceCount()).isEqualTo(3);
    }

    @Test
    void createPolicy_allAssignableDevices_onlyTheGivenDevicesCheckedAndTheResolvedOnesHandedToTheValidator() {
        // setup
        stubAssignableMachineIds(List.of("machine-7"));
        when(deviceService.findDeviceIdsAmong(List.of("machine-7"), null, null)).thenReturn(List.of("machine-7"));

        // execution
        osUpdatePolicyService.createPolicy(osUpdatePolicyInput, EVERY_ASSIGNABLE_DEVICE);

        // verifications
        verify(deviceService).findByMachineIds(List.of("machine-3", "machine-4"));
        verify(deviceOsStateRepository).findByTenantIdAndMachineIdIn(TENANT_ID, List.of("machine-3", "machine-4"));
        OsUpdatePolicyValidationContext expectedValidationContext = expectedValidationContext()
                .allAssignableDevicesAsked(true)
                .allAssignableMachineIds(List.of("machine-7"))
                .otherOsUpdatePolicies(List.of(laptopsPolicy, kiosksPolicy))
                .addedMachineIds(List.of("machine-3", "machine-4"))
                .addedDeviceOsStates(List.of(storedDeviceOsState("machine-3"), storedDeviceOsState("machine-4")))
                .build();
        verify(osUpdatePolicyValidator).validate(expectedValidationContext);
    }

    @Test
    void createPolicy_allAssignableDevicesAndNoGivenDevice_savedWithTheResolvedDevicesAndNoDeviceChecked() {
        // setup
        stubAssignableMachineIds(List.of("machine-7", "machine-8"));
        osUpdatePolicyInput.setMachineIds(List.of());
        when(deviceService.findDeviceIdsAmong(List.of("machine-7", "machine-8"), null, null))
                .thenReturn(List.of("machine-7", "machine-8"));

        // execution
        OsUpdatePolicyResponse created = osUpdatePolicyService.createPolicy(osUpdatePolicyInput, EVERY_ASSIGNABLE_DEVICE);

        // verifications
        assertThat(created.getMachineIds()).containsExactly("machine-7", "machine-8");
        verify(deviceService, never()).findByMachineIds(any());
        OsUpdatePolicyValidationContext expectedValidationContext = expectedValidationContext()
                .allAssignableDevicesAsked(true)
                .allAssignableMachineIds(List.of("machine-7", "machine-8"))
                .otherOsUpdatePolicies(List.of(laptopsPolicy, kiosksPolicy))
                .build();
        verify(osUpdatePolicyValidator).validate(expectedValidationContext);
    }

    @Test
    void createPolicy_noAllAssignableDevices_assignableDevicesNotRead() {
        // execution
        osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null);

        // verifications
        verify(deviceOsStateRepository, never()).findByTenantIdAndPlatform(any(), any());
        verify(osUpdatePolicyDeviceChecker, never()).selectAssignableMachineIds(any());
        verify(deviceService, never()).findDeviceIdsAmong(any(), any(), any());
    }

    @Test
    void createPolicy_deviceGivenTwice_storedOnce() {
        // setup
        osUpdatePolicyInput.setMachineIds(List.of("machine-3", "machine-4", "machine-3"));

        // execution
        OsUpdatePolicyResponse created = osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null);

        // verifications
        assertThat(created.getMachineIds()).containsExactly("machine-3", "machine-4");
    }

    @Test
    void updatePolicy_allAssignableDevices_resolvedAmongTheDevicesNoPolicyNamesAndAddedToTheGivenOnes() {
        // setup
        stubAssignableMachineIds(List.of("machine-7", "machine-8"));
        osUpdatePolicyInput.setMachineIds(List.of("machine-1"));
        OsUpdatePolicyAllAssignableDevicesCriteria osUpdatePolicyAllAssignableDevicesCriteria =
                OsUpdatePolicyAllAssignableDevicesCriteria.builder().search("host").build();
        when(deviceService.findDeviceIdsAmong(List.of("machine-7", "machine-8"), null, "host"))
                .thenReturn(List.of("machine-8"));

        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, osUpdatePolicyAllAssignableDevicesCriteria);

        // verifications
        assertThat(updated.getMachineIds()).containsExactly("machine-1", "machine-8");
        verify(deviceService, never()).findByMachineIds(any());
        OsUpdatePolicyValidationContext expectedValidationContext = expectedValidationContext()
                .allAssignableDevicesAsked(true)
                .allAssignableMachineIds(List.of("machine-8"))
                .otherOsUpdatePolicies(List.of(laptopsPolicy))
                .build();
        verify(osUpdatePolicyValidator).validate(expectedValidationContext);
    }

    @Test
    void countDevices_everyOrganization_eachWindowsDeviceThatIsNotDeletedCountedOnceAndTheCountsAddUp() {
        // setup
        laptopsPolicy.setEnabled(true);
        OsUpdatePolicy policyWithoutDevices = policy("policy-servers", "Servers");
        policyWithoutDevices.setEnabled(true);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, kiosksPolicy, policyWithoutDevices);
        List<DeviceOsState> windowsDeviceOsStates = List.of(
                deviceOsStateOfAPolicy("machine-1", "policy-kiosks"),
                deviceOsStateOfAPolicy("machine-2", "policy-laptops"),
                deviceOsState("machine-3", OsPlatform.WINDOWS), deviceOsState("machine-4", OsPlatform.WINDOWS),
                deviceOsState("machine-5", OsPlatform.WINDOWS));
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID)).thenReturn(osUpdatePolicies);
        when(deviceOsStateRepository.findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS))
                .thenReturn(windowsDeviceOsStates);
        when(osUpdatePolicyDeviceChecker.selectAssignableMachineIds(windowsDeviceOsStates))
                .thenReturn(List.of("machine-3", "machine-5"));
        OsUpdatePolicyDeviceCounts expectedDeviceCounts = OsUpdatePolicyDeviceCounts.builder()
                .deviceCount(5)
                .enabledPolicyDeviceCount(1)
                .enabledPolicyCount(1)
                .disabledPolicyDeviceCount(1)
                .noPolicyDeviceCount(2)
                .notManageableDeviceCount(1)
                .build();

        // execution
        OsUpdatePolicyDeviceCounts deviceCounts = osUpdatePolicyService.countDevices(List.of());

        // verifications
        assertThat(deviceCounts).isEqualTo(expectedDeviceCounts);
        int countedInOnePlace = deviceCounts.getEnabledPolicyDeviceCount() + deviceCounts.getDisabledPolicyDeviceCount()
                + deviceCounts.getNoPolicyDeviceCount() + deviceCounts.getNotManageableDeviceCount();
        assertThat(countedInOnePlace).isEqualTo(deviceCounts.getDeviceCount());
        verify(deviceService, never()).findDeviceIdsOfOrganizations(any());
    }

    @Test
    void countDevices_organizations_onlyTheirDevicesAndThePoliciesThatNameThem() {
        // setup
        laptopsPolicy.setEnabled(true);
        kiosksPolicy.setEnabled(true);
        List<String> organizationIds = List.of("org-1");
        DeviceOsState ofTheLaptopsPolicy = deviceOsStateOfAPolicy("machine-2", "policy-laptops");
        DeviceOsState inNoPolicy = deviceOsState("machine-3", OsPlatform.WINDOWS);
        List<DeviceOsState> deviceOsStatesOfTheOrganization = List.of(ofTheLaptopsPolicy, inNoPolicy);
        when(deviceOsStateRepository.findByTenantIdAndPlatformAndOrganizationIdIn(
                TENANT_ID, OsPlatform.WINDOWS, organizationIds))
                .thenReturn(deviceOsStatesOfTheOrganization);
        when(osUpdatePolicyDeviceChecker.selectAssignableMachineIds(deviceOsStatesOfTheOrganization))
                .thenReturn(List.of("machine-3"));
        OsUpdatePolicyDeviceCounts expectedDeviceCounts = OsUpdatePolicyDeviceCounts.builder()
                .deviceCount(2)
                .enabledPolicyDeviceCount(1)
                .enabledPolicyCount(1)
                .noPolicyDeviceCount(1)
                .build();

        // execution
        OsUpdatePolicyDeviceCounts deviceCounts = osUpdatePolicyService.countDevices(organizationIds);

        // verifications
        assertThat(deviceCounts).isEqualTo(expectedDeviceCounts);
        verify(deviceService, never()).findDeviceIdsOfOrganizations(any());
    }

    @Test
    void countDevices_archivedPendingDeletionAndDeletedDevicesWithAnOsState_notCounted() {
        // setup
        List<DeviceOsState> windowsDeviceOsStates = List.of(deviceOsState("machine-3", OsPlatform.WINDOWS),
                deviceOsState("machine-4", OsPlatform.WINDOWS), deviceOsState("machine-5", OsPlatform.WINDOWS),
                deviceOsState("machine-6", OsPlatform.WINDOWS));
        when(deviceOsStateRepository.findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS))
                .thenReturn(windowsDeviceOsStates);
        when(deviceService.findMachineIdsWithStatusIn(List.of("machine-3", "machine-4", "machine-5", "machine-6"),
                DeviceStatus.FROZEN)).thenReturn(Set.of("machine-4", "machine-5", "machine-6"));
        List<DeviceOsState> ofTheExistingDevice = List.of(windowsDeviceOsStates.getFirst());
        when(osUpdatePolicyDeviceChecker.selectAssignableMachineIds(ofTheExistingDevice))
                .thenReturn(List.of("machine-3"));

        // execution
        OsUpdatePolicyDeviceCounts deviceCounts = osUpdatePolicyService.countDevices(EVERY_ORGANIZATION);

        // verifications
        assertThat(deviceCounts.getDeviceCount()).isEqualTo(1);
        assertThat(deviceCounts.getNoPolicyDeviceCount()).isEqualTo(1);
    }

    @Test
    void turnOnForAll_archivedDeviceWithAnOsState_notHandedToThePlanner() {
        // setup
        DeviceOsState ofAnArchivedDevice = deviceOsState("machine-6", OsPlatform.WINDOWS);
        List<DeviceOsState> windowsDeviceOsStates = List.of(deviceOfTheOrganization, ofAnArchivedDevice);
        when(deviceOsStateRepository.findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS))
                .thenReturn(windowsDeviceOsStates);
        when(deviceService.findMachineIdsWithStatusIn(List.of("machine-5", "machine-6"), DeviceStatus.FROZEN))
                .thenReturn(Set.of("machine-6"));
        when(osUpdatePolicyTurnOnPlanner.plan(List.of(deviceOfTheOrganization), List.of(laptopsPolicy, kiosksPolicy), NO_INCIDENT_DEFAULTS))
                .thenReturn(turnOnPlan());

        // execution
        List<OsUpdatePolicyResponse> joinedPolicies = osUpdatePolicyService.turnOnForAll(EVERY_ORGANIZATION);

        // verifications
        assertThat(joinedPolicies).isEmpty();
        verify(osUpdatePolicyTurnOnPlanner).plan(List.of(deviceOfTheOrganization), List.of(laptopsPolicy, kiosksPolicy), NO_INCIDENT_DEFAULTS);
    }

    @Test
    void queryAssignableDevices_deletedDeviceWithAnOsState_notHandedToTheRule() {
        // setup
        DeviceOsState ofADeletedDevice = deviceOsState("machine-6", OsPlatform.WINDOWS);
        DeviceOsState ofAManagedDevice = deviceOsState("machine-7", OsPlatform.WINDOWS);
        when(deviceOsStateRepository.findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS))
                .thenReturn(List.of(ofADeletedDevice, ofAManagedDevice));
        when(deviceService.findMachineIdsWithStatusIn(List.of("machine-6", "machine-7"), DeviceStatus.FROZEN))
                .thenReturn(Set.of("machine-6"));
        when(osUpdatePolicyDeviceChecker.selectAssignableMachineIds(List.of(ofAManagedDevice)))
                .thenReturn(List.of("machine-7"));

        // execution
        osUpdatePolicyService.queryAssignableDevices(NO_POLICY_ONLY, null, null, null, null);

        // verifications
        verify(deviceService).queryDevicesAmong(List.of("machine-7"), null, null, null, null);
    }

    @Test
    void countDevices_noDeviceReportedItsOs_everyCountZero() {
        // setup
        laptopsPolicy.setEnabled(true);
        when(deviceOsStateRepository.findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS)).thenReturn(List.of());

        // execution
        OsUpdatePolicyDeviceCounts deviceCounts = osUpdatePolicyService.countDevices(null);

        // verifications
        assertThat(deviceCounts).isEqualTo(OsUpdatePolicyDeviceCounts.builder().build());
    }

    @Test
    void updatePolicy_policyThatNamesNoDevice_everyDeviceChecked() {
        // setup
        storedDeviceOsState("machine-1").setOsUpdatePolicyId(null);

        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, null);

        // verifications
        verify(deviceService).findByMachineIds(List.of("machine-3", "machine-4"));
        assertThat(updated.getMachineIds()).containsExactly("machine-3", "machine-4");
    }

    @Test
    void createPolicy_refusedByTheValidator_savesNothing() {
        // setup
        doThrow(new OsUpdatePolicyConflictException("conflict")).when(osUpdatePolicyValidator)
                .validate(any());

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null))
                .isInstanceOf(OsUpdatePolicyConflictException.class);
        verify(osUpdatePolicyRepository, never()).save(any());
    }

    @Test
    void updatePolicy_existingPolicy_validatedAgainstTheOthersAndKeepsItsCreationTime() {
        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, null);

        // verifications
        OsUpdatePolicyValidationContext expectedValidationContext = expectedValidationContext()
                .otherOsUpdatePolicies(List.of(laptopsPolicy))
                .addedMachineIds(List.of("machine-3", "machine-4"))
                .addedDeviceOsStates(List.of(storedDeviceOsState("machine-3"), storedDeviceOsState("machine-4")))
                .build();
        verify(osUpdatePolicyValidator).validate(expectedValidationContext);
        assertThat(updated.getId()).isEqualTo("policy-kiosks");
        assertThat(updated.getName()).isEqualTo("Servers");
        assertThat(updated.getCreatedAt()).isEqualTo(CREATED_AT);
        assertThat(updated.getUpdatedAt()).isAfter(CREATED_AT);
    }

    @Test
    void updatePolicy_restartDeadlineChanged_theDevicesItNamedHoldTheirRestartAgain() {
        // setup
        OsUpdatePolicyInput withADeadline = osUpdatePolicyInput.toBuilder()
                .restartDeadlineSeconds(86400L)
                .build();

        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", withADeadline, null);

        // verifications
        verify(osUpdatePolicyDeviceAssigner).holdDeadlineRestartsAgain(
                argThat(osUpdatePolicy -> Long.valueOf(86400L).equals(osUpdatePolicy.getRestartDeadlineSeconds())),
                eq(List.of("machine-1")));
    }

    @Test
    void updatePolicy_restartSettingsStoredAlreadyByAFailedSave_theDevicesItNamedStillHoldTheirRestartAgain() {
        // setup
        kiosksPolicy.setRestartDeadlineSeconds(86400L);
        OsUpdatePolicyInput withTheStoredDeadline = osUpdatePolicyInput.toBuilder()
                .restartDeadlineSeconds(86400L)
                .build();

        // execution
        osUpdatePolicyService.updatePolicy("policy-kiosks", withTheStoredDeadline, null);

        // verifications
        verify(osUpdatePolicyDeviceAssigner).holdDeadlineRestartsAgain(kiosksPolicy, List.of("machine-1"));
    }

    @Test
    void createPolicy_organizationsAndProductTypeInTheInput_storedWithThePolicyAndReturned() {
        // setup
        List<String> organizationIds = List.of(ORGANIZATION_ID, OTHER_ORGANIZATION_ID);
        osUpdatePolicyInput.setOrganizationIds(organizationIds);
        osUpdatePolicyInput.setOsProductType(OsProductType.SERVER);

        // execution
        OsUpdatePolicyResponse created = osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null);

        // verifications
        verify(osUpdatePolicyRepository).save(savedOsUpdatePolicy.capture());
        assertThat(savedOsUpdatePolicy.getValue())
                .returns(organizationIds, OsUpdatePolicy::getOrganizationIds)
                .returns(OsProductType.SERVER, OsUpdatePolicy::getOsProductType);
        assertThat(created)
                .returns(organizationIds, OsUpdatePolicyResponse::getOrganizationIds)
                .returns(OsProductType.SERVER, OsUpdatePolicyResponse::getOsProductType);
    }

    @Test
    void createPolicy_noOrganizationsAndNoProductTypeInTheInput_storedWithoutThemAndReturnedAsOfEveryOrganization() {
        // execution
        OsUpdatePolicyResponse created = osUpdatePolicyService.createPolicy(osUpdatePolicyInput, null);

        // verifications
        verify(osUpdatePolicyRepository).save(savedOsUpdatePolicy.capture());
        assertThat(savedOsUpdatePolicy.getValue().getOrganizationIds()).isNull();
        assertThat(savedOsUpdatePolicy.getValue().getOsProductType()).isNull();
        assertThat(created.getOrganizationIds()).isEmpty();
        assertThat(created.getOsProductType()).isNull();
    }

    @Test
    void updatePolicy_otherOrganizationsAndProductTypeInTheInput_thoseOfThePolicyReplaced() {
        // setup
        List<String> organizationIds = List.of(OTHER_ORGANIZATION_ID);
        kiosksPolicy.setOrganizationIds(List.of(ORGANIZATION_ID));
        kiosksPolicy.setOsProductType(OsProductType.WORKSTATION);
        osUpdatePolicyInput.setOrganizationIds(organizationIds);
        osUpdatePolicyInput.setOsProductType(OsProductType.SERVER);

        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, null);

        // verifications
        verify(osUpdatePolicyRepository).save(kiosksPolicy);
        assertThat(kiosksPolicy)
                .returns(organizationIds, OsUpdatePolicy::getOrganizationIds)
                .returns(OsProductType.SERVER, OsUpdatePolicy::getOsProductType);
        assertThat(updated)
                .returns(organizationIds, OsUpdatePolicyResponse::getOrganizationIds)
                .returns(OsProductType.SERVER, OsUpdatePolicyResponse::getOsProductType);
    }

    @Test
    void updatePolicy_noOrganizationsAndNoProductTypeInTheInput_thoseOfThePolicyRemoved() {
        // setup
        kiosksPolicy.setOrganizationIds(List.of(ORGANIZATION_ID));
        kiosksPolicy.setOsProductType(OsProductType.WORKSTATION);

        // execution
        OsUpdatePolicyResponse updated = osUpdatePolicyService.updatePolicy("policy-kiosks", osUpdatePolicyInput, null);

        // verifications
        verify(osUpdatePolicyRepository).save(kiosksPolicy);
        assertThat(kiosksPolicy.getOrganizationIds()).isNull();
        assertThat(kiosksPolicy.getOsProductType()).isNull();
        assertThat(updated.getOrganizationIds()).isEmpty();
        assertThat(updated.getOsProductType()).isNull();
    }

    @Test
    void updatePolicy_unknownId_throwsNotFound() {
        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.updatePolicy("policy-x", osUpdatePolicyInput, null))
                .isInstanceOf(OsUpdatePolicyNotFoundException.class);
    }

    @Test
    void deletePolicy_existingPolicy_deletesIt() {
        // execution
        osUpdatePolicyService.deletePolicy("policy-kiosks");

        // verifications
        verify(osUpdatePolicyRepository).delete(kiosksPolicy);
    }

    @Test
    void deletePolicy_policyThatNamesDevices_theyAreReleasedBeforeItIsDeleted() {
        // execution
        osUpdatePolicyService.deletePolicy("policy-kiosks");

        // verifications
        InOrder devicesThenPolicy = inOrder(osUpdatePolicyDeviceAssigner, osUpdatePolicyRepository);
        devicesThenPolicy.verify(osUpdatePolicyDeviceAssigner).releaseDevices("policy-kiosks", List.of("machine-1"));
        devicesThenPolicy.verify(osUpdatePolicyRepository).delete(kiosksPolicy);
    }

    @Test
    void deletePolicy_devicesNotReleased_conflictAndThePolicyIsNotDeleted() {
        // setup
        doThrow(new OsUpdatePolicyConflictException(DEVICE_CHANGED_MEANWHILE))
                .when(osUpdatePolicyDeviceAssigner).releaseDevices("policy-kiosks", List.of("machine-1"));

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.deletePolicy("policy-kiosks"))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(DEVICE_CHANGED_MEANWHILE);
        verify(osUpdatePolicyRepository, never()).delete(any());
    }

    @Test
    void findPolicyOfDevice_deviceNamedByAPolicy_thatPolicyWithItsDevices() {
        // setup
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, "machine-1"))
                .thenReturn(Optional.of(storedDeviceOsState("machine-1")));

        // execution
        OsUpdatePolicyResponse found = osUpdatePolicyService.findPolicyOfDevice("machine-1");

        // verifications
        assertThat(found.getId()).isEqualTo("policy-kiosks");
        assertThat(found.getMachineIds()).containsExactly("machine-1");
        verify(deviceService).verifyExists("machine-1");
    }

    @Test
    void findPolicyOfDevice_noPolicyNamesTheDevice_null() {
        // setup
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, "machine-3"))
                .thenReturn(Optional.of(storedDeviceOsState("machine-3")));

        // execution
        OsUpdatePolicyResponse found = osUpdatePolicyService.findPolicyOfDevice("machine-3");

        // verifications
        assertThat(found).isNull();
    }

    @Test
    void findPolicyOfDevice_deviceThatNeverReportedItsOs_null() {
        // setup
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, "machine-9")).thenReturn(Optional.empty());

        // execution
        OsUpdatePolicyResponse found = osUpdatePolicyService.findPolicyOfDevice("machine-9");

        // verifications
        assertThat(found).isNull();
    }

    @Test
    void findPolicyOfDevice_deviceOfAPolicyThatIsNotStored_null() {
        // setup
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, "machine-9"))
                .thenReturn(Optional.of(deviceOsStateOfAPolicy("machine-9", "policy-gone")));

        // execution
        OsUpdatePolicyResponse found = osUpdatePolicyService.findPolicyOfDevice("machine-9");

        // verifications
        assertThat(found).isNull();
    }

    @Test
    void getPolicy_existingPolicy_itsResponseWithTheDevicesWhoseStatesNameIt() {
        // setup
        storedDeviceOsState("machine-3").setOsUpdatePolicyId("policy-kiosks");

        // execution
        OsUpdatePolicyResponse found = osUpdatePolicyService.getPolicy("policy-kiosks");

        // verifications
        assertThat(found.getId()).isEqualTo("policy-kiosks");
        assertThat(found.getMachineIds()).containsExactly("machine-1", "machine-3");
        assertThat(found.getDeviceCount()).isEqualTo(2);
    }

    @Test
    void listPolicies_policiesOfTheTenant_eachWithTheDevicesWhoseStatesNameItAsTheyWereCreated() {
        // setup
        OsUpdatePolicy policyWithoutDevices = policy("policy-servers", "Servers");
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy, policyWithoutDevices));

        // execution
        List<OsUpdatePolicyResponse> listed = osUpdatePolicyService.listPolicies();

        // verifications
        assertThat(listed)
                .extracting(OsUpdatePolicyResponse::getId, OsUpdatePolicyResponse::getMachineIds)
                .containsExactly(
                        tuple("policy-laptops", List.of("machine-2")),
                        tuple("policy-kiosks", List.of("machine-1")),
                        tuple("policy-servers", List.of()));
        verify(deviceOsStateRepository).findByTenantIdAndOsUpdatePolicyIdIn(
                TENANT_ID, List.of("policy-laptops", "policy-kiosks", "policy-servers"));
    }

    @ParameterizedTest
    @CsvSource({
            "DESC, policy-kiosks, policy-laptops, policy-desks, policy-servers",
            "ASC, policy-servers, policy-laptops, policy-desks, policy-kiosks"})
    void listPolicies_sortByDeviceCount_byTheirDevicesAndPoliciesOfTheSameCountAsTheyWereCreated(
            SortDirection direction, String first, String second, String third, String fourth) {
        // setup
        OsUpdatePolicy desksPolicy = policy("policy-desks", "Desks");
        OsUpdatePolicy serversPolicy = policy("policy-servers", "Servers");
        storedDeviceOsStates.add(deviceOsStateOfAPolicy("machine-3", "policy-kiosks"));
        storedDeviceOsStates.add(deviceOsStateOfAPolicy("machine-4", "policy-desks"));
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy, desksPolicy, serversPolicy));
        SortInput byDeviceCount = SortInput.builder().field("deviceCount").direction(direction).build();

        // execution
        List<OsUpdatePolicyResponse> listed = osUpdatePolicyService.listPolicies(null, byDeviceCount);

        // verifications
        assertThat(listed).extracting(OsUpdatePolicyResponse::getId).containsExactly(first, second, third, fourth);
    }

    @Test
    void listPolicies_sortByAFieldTheListCannotSortBy_asTheyWereCreated() {
        // setup
        storedDeviceOsStates.add(deviceOsStateOfAPolicy("machine-3", "policy-kiosks"));
        SortInput byName = SortInput.builder().field("name").direction(SortDirection.ASC).build();

        // execution
        List<OsUpdatePolicyResponse> listed = osUpdatePolicyService.listPolicies(null, byName);

        // verifications
        assertThat(listed).extracting(OsUpdatePolicyResponse::getId).containsExactly("policy-laptops", "policy-kiosks");
    }

    @Test
    void listPolicies_productTypesFilter_policiesOfThoseTypesOnlyAndNoneWithoutAType() {
        // setup
        laptopsPolicy.setOsProductType(OsProductType.WORKSTATION);
        OsUpdatePolicy serversPolicy = policy("policy-servers", "Servers");
        serversPolicy.setOsProductType(OsProductType.SERVER);
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy, serversPolicy));
        OsUpdatePolicyFilterInput workstations =
                OsUpdatePolicyFilterInput.builder().osProductTypes(List.of(OsProductType.WORKSTATION)).build();

        // execution
        List<OsUpdatePolicyResponse> listed = osUpdatePolicyService.listPolicies(workstations, null);

        // verifications
        assertThat(listed).extracting(OsUpdatePolicyResponse::getId).containsExactly("policy-laptops");
    }

    @Test
    void listPolicies_withoutProductTypeOnly_onlyThePoliciesWithoutAType() {
        // setup
        laptopsPolicy.setOsProductType(OsProductType.WORKSTATION);
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy));
        OsUpdatePolicyFilterInput withoutType = OsUpdatePolicyFilterInput.builder().withoutOsProductType(true).build();

        // execution
        List<OsUpdatePolicyResponse> listed = osUpdatePolicyService.listPolicies(withoutType, null);

        // verifications
        assertThat(listed).extracting(OsUpdatePolicyResponse::getId).containsExactly("policy-kiosks");
    }

    @Test
    void listPolicies_productTypesAndWithoutProductType_policiesOfThoseTypesAndTheOnesWithoutAType() {
        // setup
        laptopsPolicy.setOsProductType(OsProductType.WORKSTATION);
        OsUpdatePolicy serversPolicy = policy("policy-servers", "Servers");
        serversPolicy.setOsProductType(OsProductType.SERVER);
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy, serversPolicy));
        OsUpdatePolicyFilterInput workstationsOrWithoutType = OsUpdatePolicyFilterInput.builder()
                .osProductTypes(List.of(OsProductType.WORKSTATION))
                .withoutOsProductType(true)
                .build();

        // execution
        List<OsUpdatePolicyResponse> listed = osUpdatePolicyService.listPolicies(workstationsOrWithoutType, null);

        // verifications
        assertThat(listed).extracting(OsUpdatePolicyResponse::getId).containsExactly("policy-laptops", "policy-kiosks");
    }

    @Test
    void listPolicies_organizationsFilter_policiesNamingOneOfThemAndTheOnesOfEveryOrganization() {
        // setup
        laptopsPolicy.setOrganizationIds(List.of(OTHER_ORGANIZATION_ID, ORGANIZATION_ID));
        kiosksPolicy.setOrganizationIds(List.of(OTHER_ORGANIZATION_ID));
        OsUpdatePolicy everyOrganizationPolicy = policy("policy-all", "All");
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy, everyOrganizationPolicy));
        OsUpdatePolicyFilterInput ofTheOrganization =
                OsUpdatePolicyFilterInput.builder().organizationIds(List.of(ORGANIZATION_ID)).build();

        // execution
        List<OsUpdatePolicyResponse> listed = osUpdatePolicyService.listPolicies(ofTheOrganization, null);

        // verifications
        assertThat(listed).extracting(OsUpdatePolicyResponse::getId).containsExactly("policy-laptops", "policy-all");
    }

    @Test
    void getPolicyFilters_typesAndOrganizationsFiltered_eachDropdownCountedWithoutItsOwnFilter() {
        // setup
        laptopsPolicy.setOsProductType(OsProductType.WORKSTATION);
        laptopsPolicy.setOrganizationIds(List.of(ORGANIZATION_ID));
        kiosksPolicy.setOsProductType(OsProductType.WORKSTATION);
        kiosksPolicy.setOrganizationIds(List.of(OTHER_ORGANIZATION_ID));
        OsUpdatePolicy serversPolicy = policy("policy-servers", "Servers");
        serversPolicy.setOsProductType(OsProductType.SERVER);
        OsUpdatePolicy policyWithoutAType = policy("policy-manual", "Manual");
        policyWithoutAType.setOrganizationIds(List.of(ORGANIZATION_ID));
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy, serversPolicy, policyWithoutAType));
        when(organizationRepository.findByOrganizationIdIn(Set.of(ORGANIZATION_ID, OTHER_ORGANIZATION_ID, "org-3")))
                .thenReturn(List.of(
                        Organization.builder().organizationId(ORGANIZATION_ID).name("Acme").build(),
                        Organization.builder().organizationId(OTHER_ORGANIZATION_ID).name("Globex").build()));
        OsUpdatePolicyFilterInput filterInput = OsUpdatePolicyFilterInput.builder()
                .osProductTypes(List.of(OsProductType.WORKSTATION))
                .organizationIds(List.of(ORGANIZATION_ID, "org-3"))
                .build();

        // execution
        OsUpdatePolicyFilters filters = osUpdatePolicyService.getPolicyFilters(filterInput);

        // verifications
        assertThat(filters.getOsProductTypes())
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getCount)
                .containsExactly(tuple("WORKSTATION", 1), tuple("SERVER", 1));
        assertThat(filters.getOrganizationIds())
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getLabel,
                        OsUpdateFilterOption::getCount)
                .containsExactly(
                        tuple(ORGANIZATION_ID, "Acme", 1),
                        tuple(OTHER_ORGANIZATION_ID, "Globex", 1),
                        tuple("org-3", "org-3", 0));
        assertThat(filters.getWithoutOsProductTypeCount()).isEqualTo(1);
        assertThat(filters.getFilteredCount()).isEqualTo(1);
    }

    @Test
    void getPolicyFilters_withoutProductTypeFiltered_theTypelessCountedAsAnOptionAndInTheFilteredCount() {
        // setup
        laptopsPolicy.setOsProductType(OsProductType.WORKSTATION);
        OsUpdatePolicy serversPolicy = policy("policy-servers", "Servers");
        serversPolicy.setOsProductType(OsProductType.SERVER);
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(laptopsPolicy, kiosksPolicy, serversPolicy));
        OsUpdatePolicyFilterInput withoutType = OsUpdatePolicyFilterInput.builder().withoutOsProductType(true).build();

        // execution
        OsUpdatePolicyFilters filters = osUpdatePolicyService.getPolicyFilters(withoutType);

        // verifications
        assertThat(filters.getOsProductTypes())
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getCount)
                .containsExactly(tuple("WORKSTATION", 1), tuple("SERVER", 1));
        assertThat(filters.getWithoutOsProductTypeCount()).isEqualTo(1);
        assertThat(filters.getFilteredCount()).isEqualTo(1);
    }

    @Test
    void getPolicyFilters_policyOfEveryOrganization_countedInEachOrganization() {
        // setup
        laptopsPolicy.setOrganizationIds(List.of(ORGANIZATION_ID));
        when(organizationRepository.findByOrganizationIdIn(Set.of(ORGANIZATION_ID))).thenReturn(List.of());

        // execution
        OsUpdatePolicyFilters filters = osUpdatePolicyService.getPolicyFilters(null);

        // verifications
        assertThat(filters.getOrganizationIds())
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getCount)
                .containsExactly(tuple(ORGANIZATION_ID, 2));
        assertThat(filters.getFilteredCount()).isEqualTo(2);
    }

    @Test
    void getPolicy_unknownId_throwsNotFound() {
        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.getPolicy("policy-x"))
                .isInstanceOf(OsUpdatePolicyNotFoundException.class);
    }

    @Test
    void findPolicy_existingPolicy_itsResponse() {
        // execution
        Optional<OsUpdatePolicyResponse> found = osUpdatePolicyService.findPolicy("policy-kiosks");

        // verifications
        assertThat(found).hasValueSatisfying(response -> assertThat(response.getId()).isEqualTo("policy-kiosks"));
    }

    @Test
    void findPolicy_unknownId_empty() {
        // execution
        Optional<OsUpdatePolicyResponse> found = osUpdatePolicyService.findPolicy("policy-x");

        // verifications
        assertThat(found).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    void previewTurnOnForAll_noOrganizationAsked_everyDeviceOfTheTenantPlannedAndNothingSaved(
            List<String> organizationIds) {
        // setup
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = turnOnPlan();
        OsUpdatePolicyTurnOnPreviewResponse previewOfThePlan = new OsUpdatePolicyTurnOnPreviewResponse();
        stubTurnOnPlan(tenantDeviceOsStates, osUpdatePolicyTurnOnPlan);
        when(osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan, Map.of()))
                .thenReturn(previewOfThePlan);

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview = osUpdatePolicyService.previewTurnOnForAll(organizationIds);

        // verifications
        assertThat(preview).isSameAs(previewOfThePlan);
        verify(osUpdatePolicyRepository, never()).save(any());
    }

    @Test
    void previewTurnOnForAll_organizationsAsked_onlyTheDevicesOfThoseOrganizationsPlanned() {
        // setup
        List<String> organizationIds = List.of(ORGANIZATION_ID);
        List<DeviceOsState> devicesOfTheOrganizations = List.of(deviceOfTheOrganization);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, kiosksPolicy);
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = turnOnPlan();
        OsUpdatePolicyTurnOnPreviewResponse previewOfThePlan = new OsUpdatePolicyTurnOnPreviewResponse();
        when(deviceOsStateRepository.findByTenantIdAndPlatformAndOrganizationIdIn(
                TENANT_ID, OsPlatform.WINDOWS, organizationIds)).thenReturn(devicesOfTheOrganizations);
        when(osUpdatePolicyTurnOnPlanner.plan(devicesOfTheOrganizations, osUpdatePolicies, NO_INCIDENT_DEFAULTS))
                .thenReturn(osUpdatePolicyTurnOnPlan);
        when(osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan, Map.of()))
                .thenReturn(previewOfThePlan);

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview = osUpdatePolicyService.previewTurnOnForAll(organizationIds);

        // verifications
        assertThat(preview).isSameAs(previewOfThePlan);
        verify(deviceOsStateRepository, never()).findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS);
        verify(osUpdatePolicyRepository, never()).save(any());
    }

    @Test
    void previewTurnOnForAll_storedAndNewTargets_theDevicesTheStoredPoliciesNameNowHandedToTheMapper() {
        // setup
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = turnOnPlan(
                turnOnTarget(laptopsPolicy, List.of("machine-5")), turnOnTarget(newPolicy, List.of("machine-6")));
        OsUpdatePolicyTurnOnPreviewResponse previewOfThePlan = new OsUpdatePolicyTurnOnPreviewResponse();
        Map<String, List<String>> machineIdsByPolicyId = Map.of("policy-laptops", List.of("machine-2"));
        stubTurnOnPlan(tenantDeviceOsStates, osUpdatePolicyTurnOnPlan);
        when(osUpdatePolicyTurnOnResponseMapper.toPreviewResponse(osUpdatePolicyTurnOnPlan, machineIdsByPolicyId))
                .thenReturn(previewOfThePlan);

        // execution
        OsUpdatePolicyTurnOnPreviewResponse preview = osUpdatePolicyService.previewTurnOnForAll(EVERY_ORGANIZATION);

        // verifications
        assertThat(preview).isSameAs(previewOfThePlan);
        verify(deviceOsStateRepository).findByTenantIdAndOsUpdatePolicyIdIn(TENANT_ID, List.of("policy-laptops"));
        verifyNoInteractions(osUpdatePolicyDeviceAssigner);
    }

    @Test
    void turnOnForAll_organizationsAsked_onlyTheDevicesOfThoseOrganizationsPlacedInTheirPolicy() {
        // setup
        List<String> organizationIds = List.of(ORGANIZATION_ID, OTHER_ORGANIZATION_ID);
        List<DeviceOsState> devicesOfTheOrganizations = List.of(deviceOfTheOrganization);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, kiosksPolicy);
        OsUpdatePolicyTurnOnTarget laptopsTarget = turnOnTarget(laptopsPolicy, List.of("machine-5"));
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = turnOnPlan(laptopsTarget);
        when(deviceOsStateRepository.findByTenantIdAndPlatformAndOrganizationIdIn(
                TENANT_ID, OsPlatform.WINDOWS, organizationIds)).thenReturn(devicesOfTheOrganizations);
        when(osUpdatePolicyTurnOnPlanner.plan(devicesOfTheOrganizations, osUpdatePolicies, NO_INCIDENT_DEFAULTS))
                .thenReturn(osUpdatePolicyTurnOnPlan);

        // execution
        List<OsUpdatePolicyResponse> joinedPolicies = osUpdatePolicyService.turnOnForAll(organizationIds);

        // verifications
        verify(osUpdatePolicyDeviceAssigner).assignDevices("policy-laptops", List.of("machine-5"));
        assertThat(joinedPolicies).extracting(OsUpdatePolicyResponse::getId).containsExactly("policy-laptops");
    }

    @Test
    void turnOnForAll_enabledStoredPolicyTarget_addedDevicesAssignedAndThePolicyIsNotSaved() {
        // setup
        laptopsPolicy.setEnabled(true);
        List<String> addedMachineIds = List.of("machine-5", "machine-7");
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = turnOnPlan(turnOnTarget(laptopsPolicy, addedMachineIds));
        stubTurnOnPlan(tenantDeviceOsStates, osUpdatePolicyTurnOnPlan);

        // execution
        osUpdatePolicyService.turnOnForAll(EVERY_ORGANIZATION);

        // verifications
        verify(osUpdatePolicyDeviceAssigner).assignDevices("policy-laptops", addedMachineIds);
        verify(osUpdatePolicyRepository, never()).save(any());
        assertThat(laptopsPolicy.getUpdatedAt()).isEqualTo(CREATED_AT);
    }

    @Test
    void turnOnForAll_disabledStoredPolicyTarget_turnedOnAndSavedBeforeTheAddedDevicesAreAssigned() {
        // setup
        List<String> addedMachineIds = List.of("machine-5");
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = turnOnPlan(turnOnTarget(laptopsPolicy, addedMachineIds));
        stubTurnOnPlan(tenantDeviceOsStates, osUpdatePolicyTurnOnPlan);

        // execution
        List<OsUpdatePolicyResponse> joinedPolicies = osUpdatePolicyService.turnOnForAll(EVERY_ORGANIZATION);

        // verifications
        InOrder policyThenDevices = inOrder(osUpdatePolicyRepository, osUpdatePolicyDeviceAssigner);
        policyThenDevices.verify(osUpdatePolicyRepository).save(laptopsPolicy);
        policyThenDevices.verify(osUpdatePolicyDeviceAssigner).assignDevices("policy-laptops", addedMachineIds);
        assertThat(laptopsPolicy.isEnabled()).isTrue();
        assertThat(laptopsPolicy.getUpdatedAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        assertThat(joinedPolicies).extracting(OsUpdatePolicyResponse::isEnabled).containsExactly(true);
    }

    @Test
    void turnOnForAll_disabledStoredPolicyTarget_policyStateSentToItsStoredDevices() {
        // setup
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                turnOnPlan(turnOnTarget(laptopsPolicy, List.of("machine-5")));
        stubTurnOnPlan(tenantDeviceOsStates, osUpdatePolicyTurnOnPlan);

        // execution
        osUpdatePolicyService.turnOnForAll(EVERY_ORGANIZATION);

        // verifications
        verify(osUpdatePolicyStateService).sendToDevices(List.of("machine-2"));
    }

    @Test
    void turnOnForAll_newPolicyTarget_savedForTheTenantWithBothDates() {
        // setup
        List<String> addedMachineIds = List.of("machine-6");
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = turnOnPlan(turnOnTarget(newPolicy, addedMachineIds));
        stubTurnOnPlan(tenantDeviceOsStates, osUpdatePolicyTurnOnPlan);

        // execution
        osUpdatePolicyService.turnOnForAll(EVERY_ORGANIZATION);

        // verifications
        Instant now = Instant.now();
        verify(osUpdatePolicyRepository).save(newPolicy);
        assertThat(newPolicy.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(newPolicy.getCreatedAt()).isCloseTo(now, within(1, ChronoUnit.MINUTES));
        assertThat(newPolicy.getUpdatedAt()).isEqualTo(newPolicy.getCreatedAt());
    }

    @Test
    void turnOnForAll_newPolicyTarget_addedDevicesAssignedAfterItIsSaved() {
        // setup
        List<String> addedMachineIds = List.of("machine-6");
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = turnOnPlan(turnOnTarget(newPolicy, addedMachineIds));
        stubTurnOnPlan(tenantDeviceOsStates, osUpdatePolicyTurnOnPlan);

        // execution
        osUpdatePolicyService.turnOnForAll(EVERY_ORGANIZATION);

        // verifications
        InOrder policyThenDevices = inOrder(osUpdatePolicyRepository, osUpdatePolicyDeviceAssigner);
        policyThenDevices.verify(osUpdatePolicyRepository).save(newPolicy);
        policyThenDevices.verify(osUpdatePolicyDeviceAssigner).assignDevices(NEW_POLICY_ID, addedMachineIds);
    }

    @Test
    void turnOnForAll_storedAndNewTargets_thePoliciesReturnedInTheOrderOfThePlanWithTheDevicesTheyNameNow() {
        // setup
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = turnOnPlan(
                turnOnTarget(laptopsPolicy, List.of("machine-5")), turnOnTarget(newPolicy, List.of("machine-6")));
        stubTurnOnPlan(tenantDeviceOsStates, osUpdatePolicyTurnOnPlan);
        doAnswer(invocation -> storeThePolicyOfDevices(invocation.getArgument(0), invocation.getArgument(1)))
                .when(osUpdatePolicyDeviceAssigner).assignDevices(any(), any());

        // execution
        List<OsUpdatePolicyResponse> joinedPolicies = osUpdatePolicyService.turnOnForAll(EVERY_ORGANIZATION);

        // verifications
        assertThat(joinedPolicies)
                .extracting(OsUpdatePolicyResponse::getId, OsUpdatePolicyResponse::getMachineIds)
                .containsExactly(
                        tuple("policy-laptops", List.of("machine-2", "machine-5")),
                        tuple(NEW_POLICY_ID, List.of("machine-6")));
    }

    @Test
    void turnOnForAll_devicesOfAPolicyRefused_conflictAndTheDevicesOfThePoliciesBeforeItStayAssigned() {
        // setup
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = turnOnPlan(
                turnOnTarget(laptopsPolicy, List.of("machine-5")), turnOnTarget(newPolicy, List.of("machine-6")));
        stubTurnOnPlan(tenantDeviceOsStates, osUpdatePolicyTurnOnPlan);
        doThrow(new OsUpdatePolicyConflictException(DEVICE_CHANGED_MEANWHILE))
                .when(osUpdatePolicyDeviceAssigner).assignDevices(NEW_POLICY_ID, List.of("machine-6"));

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyService.turnOnForAll(EVERY_ORGANIZATION))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(DEVICE_CHANGED_MEANWHILE);
        verify(osUpdatePolicyDeviceAssigner).assignDevices("policy-laptops", List.of("machine-5"));
    }

    @Test
    void turnOnForAll_noDeviceToPlace_noPolicyAndNothingSaved() {
        // setup
        OsUpdatePolicyTurnOnPlan nothingToDo = turnOnPlan();
        stubTurnOnPlan(tenantDeviceOsStates, nothingToDo);

        // execution
        List<OsUpdatePolicyResponse> joinedPolicies = osUpdatePolicyService.turnOnForAll(EVERY_ORGANIZATION);

        // verifications
        assertThat(joinedPolicies).isEmpty();
        verify(osUpdatePolicyRepository, never()).save(any());
        verifyNoInteractions(osUpdatePolicyDeviceAssigner);
    }

    private void stubTurnOnPlan(List<DeviceOsState> askedDeviceOsStates,
                                OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan) {
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, kiosksPolicy);
        when(deviceOsStateRepository.findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS))
                .thenReturn(askedDeviceOsStates);
        when(osUpdatePolicyTurnOnPlanner.plan(askedDeviceOsStates, osUpdatePolicies, NO_INCIDENT_DEFAULTS))
                .thenReturn(osUpdatePolicyTurnOnPlan);
    }

    private static OsUpdatePolicyTurnOnPlan turnOnPlan(OsUpdatePolicyTurnOnTarget... targets) {
        return OsUpdatePolicyTurnOnPlan.builder()
                .targets(List.of(targets))
                .notManageableDeviceOsStates(List.of())
                .productTypeNotReportedDeviceOsStates(List.of())
                .build();
    }

    private static OsUpdatePolicyTurnOnTarget turnOnTarget(OsUpdatePolicy osUpdatePolicy,
                                                           List<String> addedMachineIds) {
        return OsUpdatePolicyTurnOnTarget.builder()
                .osUpdatePolicy(osUpdatePolicy)
                .addedMachineIds(addedMachineIds)
                .build();
    }

    // Add All Devices not asked for and no device added.
    private OsUpdatePolicyValidationContext.OsUpdatePolicyValidationContextBuilder expectedValidationContext() {
        return OsUpdatePolicyValidationContext.builder()
                .osUpdatePolicyInput(osUpdatePolicyInput)
                .allAssignableMachineIds(List.of())
                .addedMachineIds(List.of())
                .addedMachines(List.of())
                .addedDeviceOsStates(List.of());
    }

    private void stubAssignableMachineIds(List<String> assignableMachineIds) {
        List<DeviceOsState> deviceOsStates = List.of(deviceOsState("machine-9", OsPlatform.WINDOWS));
        when(deviceOsStateRepository.findByTenantIdAndPlatform(TENANT_ID, OsPlatform.WINDOWS)).thenReturn(deviceOsStates);
        when(osUpdatePolicyDeviceChecker.selectAssignableMachineIds(deviceOsStates)).thenReturn(assignableMachineIds);
    }

    private DeviceOsState storedDeviceOsState(String machineId) {
        return storedDeviceOsStates.stream()
                .filter(deviceOsState -> machineId.equals(deviceOsState.getMachineId()))
                .findFirst()
                .orElseThrow();
    }

    private List<DeviceOsState> storedDeviceOsStatesOfMachines(Collection<String> machineIds) {
        return storedDeviceOsStates.stream()
                .filter(deviceOsState -> machineIds.contains(deviceOsState.getMachineId()))
                .toList();
    }

    private List<DeviceOsState> storedDeviceOsStatesOfPolicies(Collection<String> osUpdatePolicyIds) {
        return storedDeviceOsStates.stream()
                .filter(deviceOsState -> deviceOsState.getOsUpdatePolicyId() != null)
                .filter(deviceOsState -> osUpdatePolicyIds.contains(deviceOsState.getOsUpdatePolicyId()))
                .toList();
    }

    // As the assigner does: the stored states of the devices name the policy.
    private Void storeThePolicyOfDevices(String osUpdatePolicyId, Collection<String> machineIds) {
        List<DeviceOsState> deviceOsStates = storedDeviceOsStatesOfMachines(machineIds);
        deviceOsStates.forEach(deviceOsState -> deviceOsState.setOsUpdatePolicyId(osUpdatePolicyId));
        return null;
    }

    // As the repository does: a policy saved for the first time gets its id.
    private static OsUpdatePolicy storedWithAnId(OsUpdatePolicy osUpdatePolicy) {
        if (osUpdatePolicy.getId() == null) {
            osUpdatePolicy.setId(NEW_POLICY_ID);
        }
        return osUpdatePolicy;
    }

    private static DeviceOsState deviceOsState(String machineId, OsPlatform platform) {
        return DeviceOsState.builder().tenantId(TENANT_ID).machineId(machineId).platform(platform).build();
    }

    private static DeviceOsState deviceOsStateOfAPolicy(String machineId, String osUpdatePolicyId) {
        DeviceOsState deviceOsState = deviceOsState(machineId, OsPlatform.WINDOWS);
        deviceOsState.setOsUpdatePolicyId(osUpdatePolicyId);
        return deviceOsState;
    }

    private static OsUpdatePolicy policy(String id, String name) {
        return OsUpdatePolicy.builder()
                .id(id).tenantId(TENANT_ID).name(name)
                .createdAt(CREATED_AT).updatedAt(CREATED_AT)
                .build();
    }
}
