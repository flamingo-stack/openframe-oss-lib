package com.openframe.core.validation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

class TenantDomainValidatorTest {

    private final TenantDomainValidator validator = new TenantDomainValidator();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(validator, "baseDomain", "openframe.ai");
    }

    @ParameterizedTest
    @CsvSource({"63, true", "64, false"})
    void isValid_subdomainLength_validUpToTheLongestDnsLabel(int length, boolean valid) {
        assertThat(validator.isValid("a".repeat(length) + ".openframe.ai", null)).isEqualTo(valid);
    }

    @ParameterizedTest
    @ValueSource(strings = {" acme.openframe.ai", "acme.openframe.ai "})
    void isValid_spacesAroundTheDomain_false(String domain) {
        assertThat(validator.isValid(domain, null)).isFalse();
    }
}
