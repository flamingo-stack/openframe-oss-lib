package com.openframe.api.service;

import com.openframe.core.email.PublicMailDomains;
import com.openframe.core.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class DomainValidationServicePublicDomainsTest {

    private final DomainExistenceValidator validator = mock(DomainExistenceValidator.class);
    private final DomainValidationService service = new DomainValidationService(validator);

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"gmail.com, true", "runbox.com, true", "acme.com, false", "GMAIL.com, false"})
    void isGenericPublicDomain_domainAsWritten_onlyAnExactNameOfTheList(String domain, boolean expected) {
        // execution
        boolean isGeneric = service.isGenericPublicDomain(domain);

        // verifications
        assertThat(isGeneric).isEqualTo(expected);
    }

    @Test
    void isGenericPublicDomain_everyNameOfTheSharedList_true() {
        // execution
        Set<String> names = PublicMailDomains.names();

        // verifications
        assertThat(names).isNotEmpty().allMatch(service::isGenericPublicDomain);
    }

    @Test
    void validateGenericPublicDomain_publicAmongCompanyDomains_refusedWithThePublicOnesNamed() {
        // setup
        List<String> domains = List.of("acme.com", "gmail.com", "web.de");

        // execution
        BadRequestException refused = assertThrows(BadRequestException.class,
                () -> service.validateGenericPublicDomain(domains));

        // verifications
        assertThat(refused).hasMessage("Generic domains not allowed: [gmail.com, web.de]");
    }
}
