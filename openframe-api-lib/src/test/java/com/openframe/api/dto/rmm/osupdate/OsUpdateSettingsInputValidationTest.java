package com.openframe.api.dto.rmm.osupdate;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateSettingsInputValidationTest {

    private Validator validator;

    @BeforeEach
    void setUp() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void validate_switchSet_isValid(boolean addNewDevicesAutomatically) {
        // setup
        OsUpdateSettingsInput input = OsUpdateSettingsInput.builder()
                .addNewDevicesAutomatically(addNewDevicesAutomatically)
                .build();

        // execution
        Set<ConstraintViolation<OsUpdateSettingsInput>> violations = validator.validate(input);

        // verifications
        assertThat(violations).isEmpty();
    }

    @Test
    void validate_switchMissing_isValid() {
        // setup
        OsUpdateSettingsInput input = new OsUpdateSettingsInput();

        // execution
        Set<ConstraintViolation<OsUpdateSettingsInput>> violations = validator.validate(input);

        // verifications
        assertThat(violations).isEmpty();
    }
}
