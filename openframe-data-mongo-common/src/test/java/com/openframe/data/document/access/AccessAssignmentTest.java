package com.openframe.data.document.access;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccessAssignmentTest {

    @Test
    void allCustomers_isTheAllTypeWithNoIds() {
        ScopeAssignment scope = ScopeAssignment.allCustomers();

        assertThat(scope.getType()).isEqualTo(ScopeType.ALL);
        assertThat(scope.getOrganizationIds()).isEmpty();
    }

    @Test
    void anAssignmentIsStaffUnlessSaidOtherwise() {
        AccessAssignment access = AccessAssignment.builder().roleId("TECHNICIAN").build();

        assertThat(access.getUserType()).isEqualTo(UserType.STAFF);
        assertThat(access.getScope()).isNull();
    }
}
