package com.openframe.data.document.organization;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class OrganizationTest {

    @ParameterizedTest
    @CsvSource({"ACTIVE, true", "ARCHIVED, false", "DELETED, false"})
    void isActive_onlyAnActiveOrganization(OrganizationStatus status, boolean active) {
        // setup
        Organization organization = Organization.builder().status(status).build();

        // execution / verifications
        assertThat(organization.isActive()).isEqualTo(active);
    }

    @Test
    void isActive_withoutAStatus_isActive() {
        // setup
        Organization organization = Organization.builder().status(null).build();

        // execution / verifications
        assertThat(organization.isActive()).isTrue();
    }
}
