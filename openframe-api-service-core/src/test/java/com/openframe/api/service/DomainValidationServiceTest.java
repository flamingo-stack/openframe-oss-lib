package com.openframe.api.service;

import com.openframe.core.exception.BadRequestException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DomainValidationServiceTest {

    private final DomainExistenceValidator validator = mock(DomainExistenceValidator.class);
    private final DomainValidationService service = new DomainValidationService(validator);

    @Test
    void isHeldElsewhere_noDomains_falseWithoutAsking() {
        assertThat(service.isHeldElsewhere(List.of())).isFalse();
        verifyNoInteractions(validator);
    }

    @Test
    void isHeldElsewhere_domainOfAnotherTenant_true() {
        when(validator.anyExists(List.of("acme.com"))).thenReturn(true);

        assertThat(service.isHeldElsewhere(List.of("acme.com"))).isTrue();
    }

    @Test
    void isHeldElsewhere_freeDomain_false() {
        when(validator.anyExists(List.of("acme.com"))).thenReturn(false);

        assertThat(service.isHeldElsewhere(List.of("acme.com"))).isFalse();
    }

    @Test
    void validateExists_domainOfAnotherTenant_refused() {
        when(validator.anyExists(List.of("acme.com"))).thenReturn(true);

        assertThatThrownBy(() -> service.validateExists(List.of("acme.com")))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void validateExists_freeDomain_accepted() {
        when(validator.anyExists(List.of("acme.com"))).thenReturn(false);

        assertThatCode(() -> service.validateExists(List.of("acme.com"))).doesNotThrowAnyException();
    }
}
