package com.openframe.api.service.rmm.osupdate;

import static org.assertj.core.api.Assertions.tuple;
import java.time.DayOfWeek;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

class OsUpdatePolicyValidatorTest {

    private final OsUpdatePolicyValidator osUpdatePolicyValidator = new OsUpdatePolicyValidator();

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
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of())).doesNotThrowAnyException();
    }

    @Test
    void validate_blankNameAndNoDevices_namesBothFields() {
        // setup
        osUpdatePolicyInput.name(" ").machineIds(List.of());

        // execution, verifications
        assertFieldErrors("name", "machineIds");
    }

    @Test
    void validate_blankNameAndNoDevices_messageListsBoth() {
        // setup
        osUpdatePolicyInput.name(" ").machineIds(List.of());

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of()))
                .hasMessage("OS update policy is not valid: name must not be blank; machineIds must not be empty");
    }

    @Test
    void validate_policiesWhoseDevicesDoNotMeet_passes() {
        // setup
        OsUpdatePolicy other = policy("Servers", List.of("machine-2"));

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of(other)))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_policyNamingADeviceOfAnotherPolicy_conflictNamingTheDevice() {
        // setup
        osUpdatePolicyInput.machineIds(List.of("machine-1", "machine-2"));
        OsUpdatePolicy other = policy("Servers", List.of("machine-2"));

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of(other)))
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
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of(other)))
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
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of(other)))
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
                .daysAfterRelease(365)
                .securityOnly(true);

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of())).doesNotThrowAnyException();
    }

    @Test
    void validate_noDeadlineAndACountdownOutOfRange_passes() {
        // setup
        osUpdatePolicyInput.restartDeadlineSeconds(null).restartCountdownSeconds(5);

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of())).doesNotThrowAnyException();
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
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of())).doesNotThrowAnyException();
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
    void validate_otherPolicyOfTheOldShapeWithoutADeviceList_passes() {
        // setup
        OsUpdatePolicy oldShapePolicy = policy("Servers", null);

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of(oldShapePolicy)))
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
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of()))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_everythingOffInTheIncidentSettings_passes() {
        // setup
        osUpdatePolicyInput.incidentSettings(new OsUpdateIncidentSettings());

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of()))
                .doesNotThrowAnyException();
    }

    @Test
    void validateAddedDevices_manageableWindowsDevicesOfTheTenant_passes() {
        // setup
        List<String> addedMachineIds = List.of("machine-1", "machine-2");
        List<Machine> addedMachines = List.of(
                machine("machine-1", DeviceStatus.ONLINE), machine("machine-2", DeviceStatus.OFFLINE));
        List<DeviceOsState> addedDeviceOsStates = List.of(
                deviceOsState("machine-1", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-2", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE));

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validateAddedDevices(
                addedMachineIds, addedMachines, addedDeviceOsStates))
                .doesNotThrowAnyException();
    }

    @Test
    void validateAddedDevices_devicesThePolicyCannotTake_eachRefusedWithItsOwnReason() {
        // setup
        List<String> addedMachineIds = List.of("machine-1", "machine-2", "machine-3", "machine-4", "machine-5",
                "machine-6", "machine-7");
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

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validateAddedDevices(
                addedMachineIds, addedMachines, addedDeviceOsStates))
                .asInstanceOf(type(ValidationException.class))
                .extracting(ValidationException::getFieldErrors)
                .satisfies(fieldErrors -> assertThat(fieldErrors)
                        .extracting(ValidationException.FieldError::field, ValidationException.FieldError::message)
                        .containsExactly(
                                tuple("machineIds", "names unknown devices: machine-2, machine-3"),
                                tuple("machineIds", "names devices that sent no OS report yet: machine-4"),
                                tuple("machineIds", "names devices that are not Windows: machine-5"),
                                tuple("machineIds", "names devices that are not manageable: machine-6, machine-7")));
    }

    @Test
    void selectAssignableMachineIds_statesOfEveryKind_manageableWindowsDevicesNoPolicyNames() {
        // setup
        DeviceOsState stateWithoutManageability = deviceOsState("machine-6", OsPlatform.WINDOWS, null);
        stateWithoutManageability.setManageability(null);
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsState("machine-1", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-2", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-3", OsPlatform.MACOS, OsUpdateManageabilityState.MANAGEABLE),
                deviceOsState("machine-4", OsPlatform.WINDOWS, OsUpdateManageabilityState.NOT_MANAGEABLE),
                deviceOsState("machine-5", OsPlatform.WINDOWS, null),
                stateWithoutManageability,
                deviceOsState("machine-7", OsPlatform.WINDOWS, OsUpdateManageabilityState.MANAGEABLE));
        List<OsUpdatePolicy> osUpdatePolicies = List.of(
                policy("Laptops", List.of("machine-2")), policy("Old shape", null));

        // execution
        List<String> assignableMachineIds =
                osUpdatePolicyValidator.selectAssignableMachineIds(deviceOsStates, osUpdatePolicies);

        // verifications
        assertThat(assignableMachineIds).containsExactly("machine-1", "machine-7");
    }

    @Test
    void selectAssignableMachineIds_noStateReported_noDevice() {
        // execution
        List<String> assignableMachineIds = osUpdatePolicyValidator.selectAssignableMachineIds(List.of(), List.of());

        // verifications
        assertThat(assignableMachineIds).isEmpty();
    }

    private void assertFieldErrors(String... fields) {
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(osUpdatePolicyInput.build(), List.of()))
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
                .machineId(machineId).platform(osPlatform).manageability(osUpdateManageability)
                .build();
    }

    private static OsUpdatePolicy policy(String name, List<String> machineIds) {
        return OsUpdatePolicy.builder().id(name).name(name).machineIds(machineIds).build();
    }
}
