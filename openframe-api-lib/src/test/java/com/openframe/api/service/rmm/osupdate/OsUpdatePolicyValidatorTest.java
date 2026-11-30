package com.openframe.api.service.rmm.osupdate;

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

    private void assertFieldErrors(String... fields) {
        assertThatThrownBy(() -> osUpdatePolicyValidator.validate(command.build(), List.of()))
                .asInstanceOf(type(ValidationException.class))
                .extracting(ValidationException::getFieldErrors)
                .satisfies(fieldErrors -> assertThat(fieldErrors)
                        .extracting(ValidationException.FieldError::field)
                        .containsExactlyInAnyOrder(fields));
    }

    private static OsUpdatePolicy policy(String name, List<String> machineIds) {
        return OsUpdatePolicy.builder().id(name).name(name).machineIds(machineIds).build();
    }
}
