package com.openframe.api.dto.ticket;

import com.openframe.api.service.ticket.TicketService;
import com.openframe.data.document.ticket.TicketExternalRef;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CreateTicketInputExternalRefValidationTest {

    private Validator validator;

    @BeforeEach
    void setUp() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void validate_blankSystem_rejected(String system) {
        CreateTicketInput input = inputWith(new TicketExternalRef(system, "48213", null));

        assertThat(paths(validator.validate(input))).containsExactly("externalRef.system");
    }

    @Test
    void validate_blankExternalId_rejected() {
        CreateTicketInput input = inputWith(new TicketExternalRef("halo", " ", null));

        assertThat(paths(validator.validate(input))).containsExactly("externalRef.externalId");
    }

    @Test
    void validate_partsOverTheirLimits_rejected() {
        CreateTicketInput input = inputWith(
                new TicketExternalRef("s".repeat(51), "i".repeat(101), "https://psa.example/" + "u".repeat(2048)));

        assertThat(paths(validator.validate(input)))
                .containsExactlyInAnyOrder("externalRef.system", "externalRef.externalId", "externalRef.url");
    }

    @Test
    void validate_refAtItsLimits_accepted() {
        CreateTicketInput input = inputWith(new TicketExternalRef("s".repeat(50), "i".repeat(100), "u".repeat(2048)));

        assertThat(validator.validate(input)).isEmpty();
    }

    @Test
    void validate_noRef_accepted() {
        assertThat(validator.validate(inputWith(null))).isEmpty();
    }

    @Test
    void setExternalRef_invalidRef_rejectedByMethodValidation() throws NoSuchMethodException {
        Method method = TicketService.class.getMethod("setExternalRef",
                AuthPrincipal.class, String.class, TicketExternalRef.class);
        Object[] args = {null, "ticket-1", new TicketExternalRef("", "48213", null)};

        Set<ConstraintViolation<TicketService>> violations =
                validator.forExecutables().validateParameters(mock(TicketService.class), method, args);

        assertThat(violations).extracting(v -> v.getPropertyPath().toString())
                .containsExactly("setExternalRef.externalRef.system");
    }

    private static CreateTicketInput inputWith(TicketExternalRef ref) {
        return CreateTicketInput.builder().title("Printer is offline").externalRef(ref).build();
    }

    private static Set<String> paths(Set<ConstraintViolation<CreateTicketInput>> violations) {
        return violations.stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }
}
