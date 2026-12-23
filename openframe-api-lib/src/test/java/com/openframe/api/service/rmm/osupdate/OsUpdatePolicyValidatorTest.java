package com.openframe.api.service.rmm.osupdate;

import static org.assertj.core.api.Assertions.tuple;
import java.time.DayOfWeek;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import com.openframe.api.service.mdm.WindowsProfileTicketRuleValidator;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class OsUpdatePolicyValidatorTest {

    private static final String KIOSKS_TAKE_THE_SAME_DEVICES =
            "The policy 'Kiosks' already takes the devices of the same organization and type";
    private static final List<String> EVERY_ORGANIZATION = null;
    private static final List<String> NO_ORGANIZATION_CHOSEN = List.of();
    private static final OsProductType NO_PRODUCT_TYPE = null;

    private static final String TENANT_ID = "tenant-1";

    private final WindowsProfileTicketRuleValidator windowsProfileTicketRuleValidator =
            mock(WindowsProfileTicketRuleValidator.class);
    private static final String UNKNOWN_ORGANIZATION_ID = "org-unknown";

    // Every organization the tenant has, except UNKNOWN_ORGANIZATION_ID.
    private final OrganizationRepository organizationRepository = mock(OrganizationRepository.class,
            invocation -> ((Set<?>) invocation.getArgument(0)).stream()
                    .map(String.class::cast)
                    .filter(organizationId -> !UNKNOWN_ORGANIZATION_ID.equals(organizationId))
                    .map(organizationId -> Organization.builder().organizationId(organizationId).build())
                    .toList());
    private final OsUpdatePolicyValidator osUpdatePolicyValidator = new OsUpdatePolicyValidator(
            new OsUpdatePolicyDeviceChecker(), windowsProfileTicketRuleValidator, () -> TENANT_ID,
            organizationRepository);

    private final Map<String, String> osUpdatePolicyIdByMachineId = new HashMap<>();

    private OsUpdatePolicyInput.OsUpdatePolicyInputBuilder osUpdatePolicyInput;

    @BeforeEach
    void setUp() {
        osUpdatePolicyInput = OsUpdatePolicyInput.builder()
                .name("Laptops")
                .machineIds(List.of("machine-1"));
    }

    @Test
    void validate_policyWithNoOtherPolicy_passes() {
        // execution, verifications
        assertThatCode(() -> validate(List.of())).doesNotThrowAnyException();
    }

    @Test
    void validate_blankNameAndNoDevices_namesOnlyTheName() {
        // setup
        osUpdatePolicyInput.name(" ").machineIds(List.of());

        // execution, verifications
        assertFieldErrors("name");
    }

    @Test
    void validate_policiesWhoseDevicesDoNotMeet_passes() {
        // setup
        OsUpdatePolicy other = policy("Servers", List.of("machine-2"));

        // execution, verifications
        assertThatCode(() -> validate(List.of(other)))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_policyNamingADeviceOfAnotherPolicy_conflictNamingTheDevice() {
        // setup
        osUpdatePolicyInput.machineIds(List.of("machine-1", "machine-2"));
        OsUpdatePolicy other = policy("Servers", List.of("machine-2"));

        // execution, verifications
        assertThatThrownBy(() -> validate(List.of(other)))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessageContaining("Servers")
                .hasMessageContaining("machine-2")
                .hasMessageNotContaining("machine-1");
    }

    @Test
    void validate_policySharingTwelveDevicesWithAnother_conflictNamingTenAndTheNumberOfTheRest() {
        // setup
        List<String> machineIds = IntStream.rangeClosed(1, 12).mapToObj(number -> "machine-" + number).toList();
        osUpdatePolicyInput.machineIds(machineIds);
        OsUpdatePolicy other = policy("Servers", machineIds);

        // execution, verifications
        assertThatThrownBy(() -> validate(List.of(other)))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessageContaining("machine-10 and 2 more")
                .hasMessageNotContaining("machine-11");
    }

    @Test
    void validate_policySharingTenDevicesWithAnother_conflictNamingAllOfThem() {
        // setup
        List<String> machineIds = IntStream.rangeClosed(1, 10).mapToObj(number -> "machine-" + number).toList();
        osUpdatePolicyInput.machineIds(machineIds);
        OsUpdatePolicy other = policy("Servers", machineIds);

        // execution, verifications
        assertThatThrownBy(() -> validate(List.of(other)))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessageEndingWith("machine-9, machine-10");
    }

    @Test
    void validate_policyWithEverySettingAtItsLimit_passes() {
        // setup
        OsUpdateInstallWindow overnightWindow = window(List.of(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY), "22:00", "06:00");
        osUpdatePolicyInput.enabled(true)
                .restartDeadlineSeconds(2_592_000L)
                .restartCountdownSeconds(1_800)
                .installWindow(overnightWindow)
                .daysAfterRelease(365);

        // execution, verifications
        assertThatCode(() -> validate(List.of())).doesNotThrowAnyException();
    }

    @Test
    void validate_noDeadlineAndACountdownOutOfRange_passes() {
        // setup
        osUpdatePolicyInput.restartDeadlineSeconds(null).restartCountdownSeconds(5);

        // execution, verifications
        assertThatCode(() -> validate(List.of())).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, 2_592_001})
    void validate_deadlineOutOfRange_namesTheDeadline(long restartDeadlineSeconds) {
        // setup
        osUpdatePolicyInput.restartDeadlineSeconds(restartDeadlineSeconds).restartCountdownSeconds(60);

        // execution, verifications
        assertFieldErrors("restartDeadlineSeconds");
    }

    @Test
    void validate_deadlineWithoutACountdown_namesTheCountdown() {
        // setup
        osUpdatePolicyInput.restartDeadlineSeconds(3_600L).restartCountdownSeconds(null);

        // execution, verifications
        assertFieldErrors("restartCountdownSeconds");
    }

    @ParameterizedTest
    @ValueSource(ints = {59, 1_801})
    void validate_deadlineWithACountdownOutOfRange_namesTheCountdown(int restartCountdownSeconds) {
        // setup
        osUpdatePolicyInput.restartDeadlineSeconds(3_600L).restartCountdownSeconds(restartCountdownSeconds);

        // execution, verifications
        assertFieldErrors("restartCountdownSeconds");
    }

    @ParameterizedTest
    @ValueSource(ints = {60, 1_800})
    void validate_deadlineWithACountdownAtItsLimit_passes(int restartCountdownSeconds) {
        // setup
        osUpdatePolicyInput.restartDeadlineSeconds(1L).restartCountdownSeconds(restartCountdownSeconds);

        // execution, verifications
        assertThatCode(() -> validate(List.of())).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 366})
    void validate_daysAfterReleaseOutOfRange_namesTheField(int daysAfterRelease) {
        // setup
        osUpdatePolicyInput.daysAfterRelease(daysAfterRelease);

        // execution, verifications
        assertFieldErrors("daysAfterRelease");
    }

    @Test
    void validate_windowWithNoDayAndTimesThatAreNotTimes_namesEachField() {
        // setup
        osUpdatePolicyInput.installWindow(window(List.of(), "24:00", "6:00"));

        // execution, verifications
        assertFieldErrors("installWindow.daysOfWeek", "installWindow.fromTime", "installWindow.toTime");
    }

    @Test
    void validate_windowWithNothingSet_namesEachField() {
        // setup
        osUpdatePolicyInput.installWindow(window(null, null, null));

        // execution, verifications
        assertFieldErrors("installWindow.daysOfWeek", "installWindow.fromTime", "installWindow.toTime");
    }

    @Test
    void validate_windowListingADayTwice_namesTheDays() {
        // setup
        osUpdatePolicyInput.installWindow(window(List.of(DayOfWeek.MONDAY, DayOfWeek.MONDAY), "01:00", "05:00"));

        // execution, verifications
        assertFieldErrors("installWindow.daysOfWeek");
    }

    @Test
    void validate_windowThatEndsWhenItStarts_namesTheEnd() {
        // setup
        osUpdatePolicyInput.installWindow(window(List.of(DayOfWeek.MONDAY), "01:00", "01:00"));

        // execution, verifications
        assertFieldErrors("installWindow.toTime");
    }

    @Test
    void validate_otherPolicyThatNamesNoDevice_passes() {
        // setup
        OsUpdatePolicy policyWithoutDevices = policy("Servers", List.of());

        // execution, verifications
        assertThatCode(() -> validate(List.of(policyWithoutDevices)))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_incidentWithoutASeverity_namesTheSeverity() {
        // setup
        osUpdatePolicyInput.incidentSettings(OsUpdateIncidentSettings.builder().createIncident(true).build());

        // execution, verifications
        assertFieldErrors("incidentSettings.severity");
    }

    @Test
    void validate_ticketWithoutAnIncident_namesTheTicket() {
        // setup
        osUpdatePolicyInput.incidentSettings(OsUpdateIncidentSettings.builder().createTicket(true).build());

        // execution, verifications
        assertFieldErrors("incidentSettings.createTicket");
    }

    @Test
    void validate_incidentWithASeverityAndATicket_passes() {
        // setup
        OsUpdateIncidentSettings incidentSettings = OsUpdateIncidentSettings.builder()
                .createIncident(true).severity(OsUpdateIncidentSeverity.CRITICAL).createTicket(true).build();
        osUpdatePolicyInput.incidentSettings(incidentSettings);

        // execution, verifications
        assertThatCode(() -> validate(List.of()))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_ticketStatusAndTechnician_checkedAgainstTheWorkspaceAsForAWindowsProfile() {
        // setup
        OsUpdateIncidentSettings incidentSettings = OsUpdateIncidentSettings.builder()
                .createIncident(true).severity(OsUpdateIncidentSeverity.HIGH).createTicket(true)
                .ticketStatusId("status-1").ticketAssigneeId("user-1").build();
        osUpdatePolicyInput.incidentSettings(incidentSettings);
        BadRequestException refusal = new BadRequestException("Choose an active technician from this workspace");
        doThrow(refusal).when(windowsProfileTicketRuleValidator).validate(TENANT_ID, "status-1", "user-1");

        // execution, verifications
        assertThatThrownBy(() -> validate(List.of()))
                .isSameAs(refusal);
    }

    @Test
    void validateIncidentDefaults_incidentWithoutASeverityAndATicketWithoutAnIncident_namesTheDefaultsFields() {
        // setup
        OsUpdateIncidentSettings ticketWithoutIncident = OsUpdateIncidentSettings.builder().createTicket(true).build();
        OsUpdateIncidentSettings noSeverity = OsUpdateIncidentSettings.builder().createIncident(true).build();

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validateIncidentDefaults(ticketWithoutIncident))
                .asInstanceOf(type(ValidationException.class))
                .extracting(ValidationException::getFieldErrors)
                .satisfies(fieldErrors -> assertThat(fieldErrors)
                        .extracting(ValidationException.FieldError::field)
                        .containsExactly("incidentDefaults.createTicket"));
        assertThatThrownBy(() -> osUpdatePolicyValidator.validateIncidentDefaults(noSeverity))
                .asInstanceOf(type(ValidationException.class))
                .extracting(ValidationException::getFieldErrors)
                .satisfies(fieldErrors -> assertThat(fieldErrors)
                        .extracting(ValidationException.FieldError::field)
                        .containsExactly("incidentDefaults.severity"));
    }

    @Test
    void validateIncidentDefaults_notValid_messageNamesTheSettingsNotAPolicy() {
        // setup
        OsUpdateIncidentSettings noSeverity = OsUpdateIncidentSettings.builder().createIncident(true).build();

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validateIncidentDefaults(noSeverity))
                .hasMessageStartingWith("OS update settings are not valid: incidentDefaults.severity");
    }

    @Test
    void validate_organizationTheTenantDoesNotHave_refusedNamingIt() {
        // setup
        osUpdatePolicyInput.organizationIds(List.of("org-1", UNKNOWN_ORGANIZATION_ID));

        // execution, verifications
        assertThatThrownBy(() -> validate(List.of()))
                .asInstanceOf(type(ValidationException.class))
                .extracting(ValidationException::getFieldErrors)
                .satisfies(fieldErrors -> assertThat(fieldErrors)
                        .extracting(ValidationException.FieldError::field, ValidationException.FieldError::message)
                        .containsExactly(tuple("organizationIds", "names unknown organizations: org-unknown")));
    }

    @Test
    void validateIncidentDefaults_ticketStatusAndTechnician_checkedAgainstTheWorkspace() {
        // setup
        OsUpdateIncidentSettings incidentDefaults = OsUpdateIncidentSettings.builder()
                .createIncident(true).severity(OsUpdateIncidentSeverity.HIGH).createTicket(true)
                .ticketStatusId("status-1").ticketAssigneeId("user-1").build();
        BadRequestException refusal = new BadRequestException("Choose an active technician from this workspace");
        doThrow(refusal).when(windowsProfileTicketRuleValidator).validate(TENANT_ID, "status-1", "user-1");

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validateIncidentDefaults(incidentDefaults))
                .isSameAs(refusal);
    }

    @Test
    void validate_everythingOffInTheIncidentSettings_passes() {
        // setup
        osUpdatePolicyInput.incidentSettings(new OsUpdateIncidentSettings());

        // execution, verifications
        assertThatCode(() -> validate(List.of()))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_devicesThePolicyCannotTake_oneRefusalNamingThem() {
        // setup
        List<String> machineIds = List.of("machine-1", "machine-2", "machine-3", "machine-4", "machine-5",
                "machine-6", "machine-7");
        osUpdatePolicyInput.machineIds(machineIds);
        List<Machine> addedMachines = List.of(
                machine("machine-1", DeviceStatus.ONLINE), machine("machine-3", DeviceStatus.DELETED),
                machine("machine-4", DeviceStatus.ONLINE), machine("machine-5", DeviceStatus.ONLINE),
                machine("machine-6", DeviceStatus.ONLINE), machine("machine-7", DeviceStatus.ONLINE));
        DeviceOsState stateWithoutManageability = deviceOsState("machine-7", OsPlatform.WINDOWS, null);
        stateWithoutManageability.setManageability(null);
        List<DeviceOsState> addedDeviceOsStates = List.of(
                deviceOsState("machine-1", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-3", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-5", OsPlatform.MACOS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-6", OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE),
                stateWithoutManageability);
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext()
                .addedMachineIds(machineIds)
                .addedMachines(addedMachines)
                .addedDeviceOsStates(addedDeviceOsStates)
                .build();

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext))
                .asInstanceOf(type(ValidationException.class))
                .extracting(ValidationException::getFieldErrors)
                .satisfies(fieldErrors -> assertThat(fieldErrors)
                        .extracting(ValidationException.FieldError::field, ValidationException.FieldError::message)
                        .containsExactly(tuple("machineIds", "names devices a policy cannot take: "
                                + "machine-2, machine-3, machine-4, machine-5, machine-6, machine-7")));
    }

    @Test
    void validate_deviceOfAnotherPolicyAndAnUnknownDevice_conflictFirst() {
        // setup
        List<String> machineIds = List.of("machine-1", "machine-2");
        osUpdatePolicyInput.machineIds(machineIds);
        OsUpdatePolicy other = policy("Servers", List.of("machine-2"));
        List<Machine> addedMachines = List.of(machine("machine-2", DeviceStatus.ONLINE));
        DeviceOsState deviceOsStateOfTheOtherPolicy =
                deviceOsState("machine-2", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE);
        deviceOsStateOfTheOtherPolicy.setOsUpdatePolicyId("Servers");
        List<DeviceOsState> addedDeviceOsStates = List.of(deviceOsStateOfTheOtherPolicy);
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext()
                .otherOsUpdatePolicies(List.of(other))
                .addedMachineIds(machineIds)
                .addedMachines(addedMachines)
                .addedDeviceOsStates(addedDeviceOsStates)
                .build();

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessageContaining("machine-2");
    }

    @Test
    void validate_moveDevicesAndADeviceOfAnotherPolicy_passes() {
        // setup
        OsUpdatePolicy other = policy("Servers", List.of("machine-1"));
        DeviceOsState deviceOsStateOfTheOtherPolicy = manageableWindowsDeviceOsState("machine-1");
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext()
                .otherOsUpdatePolicies(List.of(other))
                .addedMachineIds(List.of("machine-1"))
                .addedMachines(List.of(machine("machine-1", DeviceStatus.ONLINE)))
                .addedDeviceOsStates(List.of(deviceOsStateOfTheOtherPolicy))
                .moveDevices(true)
                .build();

        // execution, verifications
        assertThat(deviceOsStateOfTheOtherPolicy.getOsUpdatePolicyId()).isNotNull();
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_moveDevicesAndADeviceWeCannotManage_refused() {
        // setup
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext()
                .addedMachineIds(List.of("machine-1"))
                .addedMachines(List.of(machine("machine-1", DeviceStatus.ONLINE)))
                .addedDeviceOsStates(List.of(
                        deviceOsState("machine-1", OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE)))
                .moveDevices(true)
                .build();

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("machine-1");
    }

    @Test
    void validate_deviceOfAPolicyThatIsNotStored_refusedAsADeviceAPolicyCannotTake() {
        // setup
        osUpdatePolicyIdByMachineId.put("machine-1", "policy-gone");

        // execution, verifications
        assertThatThrownBy(() -> validate(List.of()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("OS update policy is not valid: machineIds names devices a policy cannot take: machine-1");
    }

    @Test
    void validate_devicesThePolicyAlreadyNames_notChecked() {
        // setup
        osUpdatePolicyInput.machineIds(List.of("machine-1", "machine-2"));
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext().build();

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_noGivenDeviceAndDevicesOfAllAssignableDevices_passesAndTheyAreNotChecked() {
        // setup
        osUpdatePolicyInput.machineIds(List.of());
        List<String> allAssignableMachineIds = List.of("machine-7");
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext()
                .allAssignableDevicesAsked(true)
                .allAssignableMachineIds(allAssignableMachineIds)
                .build();

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_noGivenDeviceAndAllAssignableDevicesThatMatchNoDevice_saysThePolicyWouldNameNoDevice() {
        // setup
        osUpdatePolicyInput.machineIds(List.of());
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext()
                .allAssignableDevicesAsked(true)
                .build();

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext))
                .isInstanceOf(ValidationException.class)
                .hasMessage("OS update policy is not valid: allAssignableDevices matches no device and machineIds "
                        + "is empty: the policy would name no device");
    }

    @Test
    void validate_noGivenDeviceAndNoAllAssignableDevices_passes() {
        // setup
        osUpdatePolicyInput.machineIds(null);
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext().build();

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_givenDeviceThePolicyCannotTakeAndDevicesOfAllAssignableDevices_refusedNamingTheGivenOne() {
        // setup
        List<String> allAssignableMachineIds = List.of("machine-7");
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext()
                .allAssignableDevicesAsked(true)
                .allAssignableMachineIds(allAssignableMachineIds)
                .addedMachineIds(List.of("machine-1"))
                .build();

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext))
                .hasMessage("OS update policy is not valid: machineIds names devices a policy cannot take: machine-1");
    }

    @Test
    void validate_fieldNotValidAndADeviceThePolicyCannotTake_fieldsOnly() {
        // setup
        osUpdatePolicyInput.name(" ");
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext()
                .addedMachineIds(List.of("machine-1"))
                .build();

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext))
                .hasMessage("OS update policy is not valid: name must not be blank");
    }

    @ParameterizedTest
    @MethodSource("organizationsOfTwoPoliciesThatMeet")
    void validate_anotherPolicyOfTheSameProductTypeTakesTheSameOrganization_conflictNamingThatPolicy(
            List<String> organizationIds, List<String> otherOrganizationIds) {
        // setup
        osUpdatePolicyInput.osProductType(OsProductType.WORKSTATION).organizationIds(organizationIds);
        OsUpdatePolicy other = policyOf("Kiosks", OsProductType.WORKSTATION, otherOrganizationIds);

        // execution, verifications
        assertThatThrownBy(() -> validate(List.of(other)))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(KIOSKS_TAKE_THE_SAME_DEVICES);
    }

    @ParameterizedTest
    @MethodSource("policiesThatGoTogether")
    void validate_policiesThatNeverTakeTheSameNewDevice_passes(
            OsProductType osProductType, List<String> organizationIds,
            OsProductType otherOsProductType, List<String> otherOrganizationIds) {
        // setup
        osUpdatePolicyInput.osProductType(osProductType).organizationIds(organizationIds);
        OsUpdatePolicy other = policyOf("Kiosks", otherOsProductType, otherOrganizationIds);

        // execution, verifications
        assertThatCode(() -> validate(List.of(other))).doesNotThrowAnyException();
    }

    @Test
    void validate_severalPoliciesTakeTheSameOrganization_conflictNamingTheFirstOfThoseGiven() {
        // setup
        osUpdatePolicyInput.osProductType(OsProductType.WORKSTATION).organizationIds(List.of("org-1", "org-2"));
        OsUpdatePolicy servers = policyOf("Servers", OsProductType.SERVER, List.of("org-1"));
        OsUpdatePolicy kiosks = policyOf("Kiosks", OsProductType.WORKSTATION, List.of("org-2"));
        OsUpdatePolicy desktops = policyOf("Desktops", OsProductType.WORKSTATION, List.of("org-1"));

        // execution, verifications
        assertThatThrownBy(() -> validate(List.of(servers, kiosks, desktops)))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(KIOSKS_TAKE_THE_SAME_DEVICES);
    }

    @Test
    void validate_fieldNotValidAndAnotherPolicyOfTheSameDevices_fieldsOnly() {
        // setup
        osUpdatePolicyInput.name(" ").osProductType(OsProductType.WORKSTATION);
        OsUpdatePolicy other = policyOf("Kiosks", OsProductType.WORKSTATION, EVERY_ORGANIZATION);

        // execution, verifications
        assertThatThrownBy(() -> validate(List.of(other)))
                .isInstanceOf(ValidationException.class)
                .hasMessage("OS update policy is not valid: name must not be blank");
    }

    @Test
    void validate_anotherPolicyOfTheSameDevicesThatAlsoNamesAnAddedDevice_theSameDevicesConflictFirst() {
        // setup
        osUpdatePolicyInput.osProductType(OsProductType.WORKSTATION);
        OsUpdatePolicy other = OsUpdatePolicy.builder()
                .id("Kiosks")
                .name("Kiosks")
                .osProductType(OsProductType.WORKSTATION)
                .build();
        osUpdatePolicyIdByMachineId.put("machine-1", "Kiosks");

        // execution, verifications
        assertThatThrownBy(() -> validate(List.of(other)))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage(KIOSKS_TAKE_THE_SAME_DEVICES);
    }

    private static Stream<Arguments> organizationsOfTwoPoliciesThatMeet() {
        return Stream.of(
                Arguments.of(EVERY_ORGANIZATION, EVERY_ORGANIZATION),
                Arguments.of(EVERY_ORGANIZATION, NO_ORGANIZATION_CHOSEN),
                Arguments.of(NO_ORGANIZATION_CHOSEN, EVERY_ORGANIZATION),
                Arguments.of(NO_ORGANIZATION_CHOSEN, NO_ORGANIZATION_CHOSEN),
                Arguments.of(List.of("org-1"), List.of("org-1")),
                Arguments.of(List.of("org-1", "org-2"), List.of("org-3", "org-2")));
    }

    private static Stream<Arguments> policiesThatGoTogether() {
        return Stream.of(
                Arguments.of(NO_PRODUCT_TYPE, EVERY_ORGANIZATION, OsProductType.WORKSTATION, EVERY_ORGANIZATION),
                Arguments.of(NO_PRODUCT_TYPE, List.of("org-1"), OsProductType.WORKSTATION, List.of("org-1")),
                Arguments.of(OsProductType.WORKSTATION, EVERY_ORGANIZATION, NO_PRODUCT_TYPE, EVERY_ORGANIZATION),
                Arguments.of(NO_PRODUCT_TYPE, EVERY_ORGANIZATION, NO_PRODUCT_TYPE, EVERY_ORGANIZATION),
                Arguments.of(OsProductType.WORKSTATION, EVERY_ORGANIZATION, OsProductType.SERVER, EVERY_ORGANIZATION),
                Arguments.of(OsProductType.SERVER, List.of("org-1"), OsProductType.WORKSTATION, List.of("org-1")),
                Arguments.of(OsProductType.WORKSTATION, EVERY_ORGANIZATION,
                        OsProductType.WORKSTATION, List.of("org-1")),
                Arguments.of(OsProductType.WORKSTATION, List.of("org-1"),
                        OsProductType.WORKSTATION, EVERY_ORGANIZATION),
                Arguments.of(OsProductType.WORKSTATION, List.of("org-1"),
                        OsProductType.WORKSTATION, NO_ORGANIZATION_CHOSEN),
                Arguments.of(OsProductType.WORKSTATION, List.of("org-1"),
                        OsProductType.WORKSTATION, List.of("org-2")),
                Arguments.of(OsProductType.SERVER, List.of("org-1", "org-2"),
                        OsProductType.SERVER, List.of("org-3", "org-4")));
    }

    // Every device of the input is added and is a manageable Windows device of the tenant; its state names the
    // policy of osUpdatePolicyIdByMachineId, if any.
    private void validate(List<OsUpdatePolicy> otherOsUpdatePolicies) {
        OsUpdatePolicyInput input = osUpdatePolicyInput.build();
        List<String> machineIds = input.getMachineIds();
        List<Machine> addedMachines = machineIds.stream()
                .map(machineId -> machine(machineId, DeviceStatus.ONLINE))
                .toList();
        List<DeviceOsState> addedDeviceOsStates = machineIds.stream()
                .map(this::manageableWindowsDeviceOsState)
                .toList();
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = validationContext()
                .otherOsUpdatePolicies(otherOsUpdatePolicies)
                .addedMachineIds(machineIds)
                .addedMachines(addedMachines)
                .addedDeviceOsStates(addedDeviceOsStates)
                .build();
        osUpdatePolicyValidator.validate(osUpdatePolicyValidationContext);
    }

    // The input as the test left it, Add All Devices not asked for, no other policy and no device added.
    private OsUpdatePolicyValidationContext.OsUpdatePolicyValidationContextBuilder validationContext() {
        OsUpdatePolicyInput input = osUpdatePolicyInput.build();
        return OsUpdatePolicyValidationContext.builder()
                .osUpdatePolicyInput(input)
                .allAssignableMachineIds(List.of())
                .otherOsUpdatePolicies(List.of())
                .addedMachineIds(List.of())
                .addedMachines(List.of())
                .addedDeviceOsStates(List.of());
    }

    private void assertFieldErrors(String... fields) {
        assertThatThrownBy(() -> validate(List.of()))
                .asInstanceOf(type(ValidationException.class))
                .extracting(ValidationException::getFieldErrors)
                .satisfies(fieldErrors -> assertThat(fieldErrors)
                        .extracting(ValidationException.FieldError::field)
                        .containsExactlyInAnyOrder(fields));
    }

    private static OsUpdateInstallWindow window(List<DayOfWeek> daysOfWeek, String fromTime, String toTime) {
        return OsUpdateInstallWindow.builder().daysOfWeek(daysOfWeek).fromTime(fromTime).toTime(toTime).build();
    }

    private static Machine machine(String machineId, DeviceStatus deviceStatus) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setStatus(deviceStatus);
        return machine;
    }

    private static DeviceOsState deviceOsState(String machineId, OsPlatform osPlatform,
                                               OsUpdateManageabilityState osUpdateManageabilityState) {
        OsUpdateManageability osUpdateManageability =
                OsUpdateManageability.builder().state(osUpdateManageabilityState).build();
        return DeviceOsState.builder()
                .machineId(machineId).platform(osPlatform).manageability(osUpdateManageability).osUpdateInstall(true)
                .build();
    }

    private DeviceOsState manageableWindowsDeviceOsState(String machineId) {
        DeviceOsState deviceOsState =
                deviceOsState(machineId, OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE);
        deviceOsState.setOsUpdatePolicyId(osUpdatePolicyIdByMachineId.get(machineId));
        return deviceOsState;
    }

    // machineIds: the devices whose states name the policy.
    private OsUpdatePolicy policy(String name, List<String> machineIds) {
        machineIds.forEach(machineId -> osUpdatePolicyIdByMachineId.put(machineId, name));
        return OsUpdatePolicy.builder().id(name).name(name).build();
    }

    // A policy that names no device: only its organizations and product type can meet.
    private static OsUpdatePolicy policyOf(String name, OsProductType osProductType, List<String> organizationIds) {
        return OsUpdatePolicy.builder()
                .id(name)
                .name(name)
                .osProductType(osProductType)
                .organizationIds(organizationIds)
                .build();
    }

    @Test
    void verifyDevicesToRemove_devicesThePolicyDoesNotName_refusedNamingThem() {
        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.verifyDevicesToRemove(
                List.of("machine-1", "machine-8", "machine-9"), List.of("machine-1", "machine-2")))
                .asInstanceOf(type(ValidationException.class))
                .extracting(ValidationException::getFieldErrors)
                .satisfies(fieldErrors -> assertThat(fieldErrors)
                        .extracting(ValidationException.FieldError::field, ValidationException.FieldError::message)
                        .containsExactly(tuple("removeMachineIds",
                                "names devices the policy does not name: machine-8, machine-9")));
    }

    @Test
    void verifyAddedDevices_noSettingsAndADeviceThePolicyCannotTake_refusedNamingOnlyThatDevice() {
        // setup
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = OsUpdatePolicyValidationContext.builder()
                .otherOsUpdatePolicies(List.of())
                .addedMachineIds(List.of("machine-2"))
                .addedMachines(List.of())
                .addedDeviceOsStates(List.of())
                .build();

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.verifyAddedDevices(osUpdatePolicyValidationContext))
                .isInstanceOf(ValidationException.class)
                .hasMessage("OS update policy is not valid: machineIds names devices a policy cannot take: machine-2");
    }

    @Test
    void verifyAddedDevices_deviceOfAnotherPolicy_conflictNamingThatPolicy() {
        // setup
        OsUpdatePolicy other = policy("Servers", List.of("machine-2"));
        OsUpdatePolicyValidationContext osUpdatePolicyValidationContext = OsUpdatePolicyValidationContext.builder()
                .otherOsUpdatePolicies(List.of(other))
                .addedMachineIds(List.of("machine-2"))
                .addedMachines(List.of(machine("machine-2", DeviceStatus.ONLINE)))
                .addedDeviceOsStates(List.of(manageableWindowsDeviceOsState("machine-2")))
                .build();

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.verifyAddedDevices(osUpdatePolicyValidationContext))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessage("The policy 'Servers' already names the devices machine-2");
    }

    @Test
    void verifyDevicesToRemove_devicesThePolicyNames_passes() {
        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.verifyDevicesToRemove(List.of("machine-2"),
                List.of("machine-1", "machine-2"))).doesNotThrowAnyException();
    }
}
