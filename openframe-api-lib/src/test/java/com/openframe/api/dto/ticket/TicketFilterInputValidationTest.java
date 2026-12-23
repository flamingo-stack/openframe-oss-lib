package com.openframe.api.dto.ticket;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class TicketFilterInputValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @ParameterizedTest
    @CsvSource({"50, 0", "51, 1"})
    void requesterIds_atMostFifty(int count, int expectedViolations) {
        // setup
        List<String> ids = IntStream.range(0, count).mapToObj(index -> "profile-" + index).toList();
        TicketFilterInput filter = TicketFilterInput.builder().requesterIds(ids).build();

        // execution
        Set<ConstraintViolation<TicketFilterInput>> violations = validator.validate(filter);

        // verifications
        assertThat(violations).hasSize(expectedViolations);
    }
}
