package com.openframe.core.email;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PublicMailDomainsTest {

    @ParameterizedTest
    @ValueSource(strings = {"gmail.com", "outlook.com", "icloud.com", "ukr.net", "proton.me", "GMail.Com", " gmail.com "})
    void isPublic_publicMailDomainInAnyCase_true(String domain) {
        // execution
        boolean isPublic = PublicMailDomains.isPublic(domain);

        // verifications
        assertThat(isPublic).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "acme.com", "mail.gmail.com", "gmail.com.acme.com", "ann@gmail.com"})
    void isPublic_companyDomainOrNoDomain_false(String domain) {
        // execution
        boolean isPublic = PublicMailDomains.isPublic(domain);

        // verifications
        assertThat(isPublic).isFalse();
    }

    @Test
    void names_everyDomain_lowerCaseWithoutSpaces() {
        // execution
        Set<String> names = PublicMailDomains.names();

        // verifications
        assertThat(names).isNotEmpty().allMatch(name -> name.matches("[a-z0-9.-]+\\.[a-z]+"));
    }
}
