package com.openframe.api.service.rmm.osupdate;

import static org.assertj.core.api.Assertions.tuple;
import java.time.DayOfWeek;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyCommand;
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

    private OsUpdatePolicyCommand.OsUpdatePolicyCommandBuilder command;

    @BeforeEach
    void setUp() {
        command = OsUpdatePolicyCommand.builder()
                .name("Laptops")
                .machineIds(List.of("machine-1"));
    }

    @Test
    void validate_policyWithNoOtherPolicy_passes() {
        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(command.build(), List.of())).doesNotThrowAnyException();
    }

    @Test
    void validate_blankNameAndNoDevices_namesBothFields() {
        // setup
        command.name(" ").machineIds(List.of());

        // execution, verifications
        assertFieldErrors("name", "machineIds");
    }

    @Test
    void validate_blankNameAndNoDevices_messageListsBoth() {
        // setup
        command.name(" ").machineIds(List.of());

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(command.build(), List.of()))
                .hasMessage("OS update policy is not valid: name must not be blank; machineIds must not be empty");
    }

    @Test
    void validate_policiesWhoseDevicesDoNotMeet_passes() {
        // setup
        OsUpdatePolicy other = policy("Servers", List.of("machine-2"));

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(command.build(), List.of(other)))
                .doesNotThrowAnyException();
    }

    @Test
    void validate_policyNamingADeviceOfAnotherPolicy_conflictNamingTheDevice() {
        // setup
        command.machineIds(List.of("machine-1", "machine-2"));
        OsUpdatePolicy other = policy("Servers", List.of("machine-2"));

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(command.build(), List.of(other)))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessageContaining("Servers")
                .hasMessageContaining("machine-2")
                .hasMessageNotContaining("machine-1");
    }

    @Test
    void validate_policySharingTwelveDevicesWithAnother_conflictNamingTenAndTheNumberOfTheRest() {
        // setup
        List<String> machineIds = IntStream.rangeClosed(1, 12).mapToObj(number -> "machine-" + number).toList();
        command.machineIds(machineIds);
        OsUpdatePolicy other = policy("Servers", machineIds);

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(command.build(), List.of(other)))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessageContaining("machine-10 and 2 more")
                .hasMessageNotContaining("machine-11");
    }

    @Test
    void validate_policySharingTenDevicesWithAnother_conflictNamingAllOfThem() {
        // setup
        List<String> machineIds = IntStream.rangeClosed(1, 10).mapToObj(number -> "machine-" + number).toList();
        command.machineIds(machineIds);
        OsUpdatePolicy other = policy("Servers", machineIds);

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(command.build(), List.of(other)))
                .isInstanceOf(OsUpdatePolicyConflictException.class)
                .hasMessageEndingWith("machine-9, machine-10");
    }

    @Test
    void validate_policyWithEverySettingAtItsLimit_passes() {
        // setup
        OsUpdateInstallWindow overnightWindow = window(List.of(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY), "22:00", "06:00");
        command.enabled(true)
                .restartDeadlineSeconds(2_592_000L)
                .restartCountdownSeconds(1_800)
                .installWindow(overnightWindow)
                .daysAfterRelease(365)
                .securityOnly(true);

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(command.build(), List.of())).doesNotThrowAnyException();
    }

    @Test
    void validate_noDeadlineAndACountdownOutOfRange_passes() {
        // setup
        command.restartDeadlineSeconds(null).restartCountdownSeconds(5);

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(command.build(), List.of())).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, 2_592_001})
    void validate_deadlineOutOfRange_namesTheDeadline(long restartDeadlineSeconds) {
        // setup
        command.restartDeadlineSeconds(restartDeadlineSeconds).restartCountdownSeconds(60);

        // execution, verifications
        assertFieldErrors("restartDeadlineSeconds");
    }

    @Test
    void validate_deadlineWithoutACountdown_namesTheCountdown() {
        // setup
        command.restartDeadlineSeconds(3_600L).restartCountdownSeconds(null);

        // execution, verifications
        assertFieldErrors("restartCountdownSeconds");
    }

    @ParameterizedTest
    @ValueSource(ints = {59, 1_801})
    void validate_deadlineWithACountdownOutOfRange_namesTheCountdown(int restartCountdownSeconds) {
        // setup
        command.restartDeadlineSeconds(3_600L).restartCountdownSeconds(restartCountdownSeconds);

        // execution, verifications
        assertFieldErrors("restartCountdownSeconds");
    }

    @ParameterizedTest
    @ValueSource(ints = {60, 1_800})
    void validate_deadlineWithACountdownAtItsLimit_passes(int restartCountdownSeconds) {
        // setup
        command.restartDeadlineSeconds(1L).restartCountdownSeconds(restartCountdownSeconds);

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(command.build(), List.of())).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 366})
    void validate_daysAfterReleaseOutOfRange_namesTheField(int daysAfterRelease) {
        // setup
        command.daysAfterRelease(daysAfterRelease);

        // execution, verifications
        assertFieldErrors("daysAfterRelease");
    }

    @Test
    void validate_windowWithNoDayAndTimesThatAreNotTimes_namesEachField() {
        // setup
        command.installWindow(window(List.of(), "24:00", "6:00"));

        // execution, verifications
        assertFieldErrors("installWindow.daysOfWeek", "installWindow.fromTime", "installWindow.toTime");
    }

    @Test
    void validate_windowWithNothingSet_namesEachField() {
        // setup
        command.installWindow(window(null, null, null));

        // execution, verifications
        assertFieldErrors("installWindow.daysOfWeek", "installWindow.fromTime", "installWindow.toTime");
    }

    @Test
    void validate_windowListingADayTwice_namesTheDays() {
        // setup
        command.installWindow(window(List.of(DayOfWeek.MONDAY, DayOfWeek.MONDAY), "01:00", "05:00"));

        // execution, verifications
        assertFieldErrors("installWindow.daysOfWeek");
    }

    @Test
    void validate_windowThatEndsWhenItStarts_namesTheEnd() {
        // setup
        command.installWindow(window(List.of(DayOfWeek.MONDAY), "01:00", "01:00"));

        // execution, verifications
        assertFieldErrors("installWindow.toTime");
    }

    @Test
    void validate_otherPolicyOfTheOldShapeWithoutADeviceList_passes() {
        // setup
        OsUpdatePolicy oldShapePolicy = policy("Servers", null);

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validate(command.build(), List.of(oldShapePolicy)))
                .doesNotThrowAnyException();
    }

    @Test
    void validateAddedDevices_windowsDevicesOfTheTenant_passes() {
        // setup
        List<String> addedMachineIds = List.of("machine-1", "machine-2");
        List<Machine> addedMachines = List.of(
                machine("machine-1", OsType.WINDOWS, DeviceStatus.ONLINE),
                machine("machine-2", OsType.WINDOWS, DeviceStatus.OFFLINE));

        // execution, verifications
        assertThatCode(() -> osUpdatePolicyValidator.validateAddedDevices(addedMachineIds, addedMachines))
                .doesNotThrowAnyException();
    }

    @Test
    void validateAddedDevices_unknownDeletedAndNotWindowsDevices_namesEachOfThem() {
        // setup
        List<String> addedMachineIds = List.of("machine-1", "machine-2", "machine-3", "machine-4", "machine-5");
        List<Machine> addedMachines = List.of(
                machine("machine-1", OsType.WINDOWS, DeviceStatus.ONLINE),
                machine("machine-3", OsType.WINDOWS, DeviceStatus.DELETED),
                machine("machine-4", OsType.MAC_OS, DeviceStatus.ONLINE),
                machine("machine-5", null, DeviceStatus.ONLINE));

        // execution, verifications
        assertThatThrownBy(() -> osUpdatePolicyValidator.validateAddedDevices(addedMachineIds, addedMachines))
                .asInstanceOf(type(ValidationException.class))
                .extracting(ValidationException::getFieldErrors)
                .satisfies(fieldErrors -> assertThat(fieldErrors)
                        .extracting(ValidationException.FieldError::field, ValidationException.FieldError::message)
                        .containsExactly(
                                tuple("machineIds", "names unknown devices: machine-2, machine-3"),
                                tuple("machineIds", "names devices that are not Windows: machine-4, machine-5")));
    }

    private void assertFieldErrors(String... fields) {
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(command.build(), List.of()))
                .asInstanceOf(type(ValidationException.class))
                .extracting(ValidationException::getFieldErrors)
                .satisfies(fieldErrors -> assertThat(fieldErrors)
                        .extracting(ValidationException.FieldError::field)
                        .containsExactlyInAnyOrder(fields));
    }

    private static OsUpdateInstallWindow window(List<DayOfWeek> daysOfWeek, String fromTime, String toTime) {
        return OsUpdateInstallWindow.builder().daysOfWeek(daysOfWeek).fromTime(fromTime).toTime(toTime).build();
    }

    private static Machine machine(String machineId, OsType osType, DeviceStatus deviceStatus) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setOsType(osType);
        machine.setStatus(deviceStatus);
        return machine;
    }

    private static OsUpdatePolicy policy(String name, List<String> machineIds) {
        return OsUpdatePolicy.builder().id(name).name(name).machineIds(machineIds).build();
    }
}
