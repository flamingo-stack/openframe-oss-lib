package com.openframe.security.access;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LegacyRolesTest {

    @Test
    void ownerInPerson_isAdminAndOwner() {
        assertThat(LegacyRoles.of(Access.staff(BuiltInRole.OWNER))).containsExactly("ADMIN", "OWNER");
    }

    @Test
    void ownerThroughMingo_isAdminButNotOwner() {
        Access mingo = new Access.WithRole(PrincipalType.MINGO, BuiltInRole.OWNER.getId(),
                BuiltInRole.OWNER.getTemplateLevels(), CustomerScope.allCustomers());

        assertThat(LegacyRoles.of(mingo)).containsExactly("ADMIN");
    }

    @Test
    void admin_isAdmin() {
        assertThat(LegacyRoles.of(Access.staff(BuiltInRole.ADMIN))).containsExactly("ADMIN");
    }

    @Test
    void anAdminRoleKey_hasNoLegacyRole() {
        Access key = new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.ADMIN.getId(),
                BuiltInRole.ADMIN.getTemplateLevels(), CustomerScope.allCustomers());

        assertThat(LegacyRoles.of(key)).isEmpty();
    }

    @Test
    void rolesBelowAdmin_haveNoLegacyRole() {
        assertThat(LegacyRoles.of(Access.staff(BuiltInRole.TECHNICIAN))).isEmpty();
        assertThat(LegacyRoles.of(Access.staff(BuiltInRole.READ_ONLY))).isEmpty();
    }

    @Test
    void device_isAgent_andOtherRolelessPrincipalsAreNothing() {
        assertThat(LegacyRoles.of(Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of()))))
                .containsExactly("AGENT");
        assertThat(LegacyRoles.of(Access.withoutRole(PrincipalType.FAE, CustomerScope.of(Set.of())))).isEmpty();
        assertThat(LegacyRoles.of(Access.system())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"off,OFF", "OFF,OFF", "' shadow ',SHADOW", "Enforce,ENFORCE"})
    void mode_isReadCaseInsensitively(String value, AccessMode expected) {
        assertThat(AccessMode.parse(value)).isEqualTo(expected);
    }

    @Test
    void mode_blankIsOffAndAnythingElseFailsStartup() {
        assertThat(AccessMode.parse(null)).isEqualTo(AccessMode.OFF);
        assertThat(AccessMode.parse(" ")).isEqualTo(AccessMode.OFF);
        assertThatThrownBy(() -> AccessMode.parse("on")).isInstanceOf(IllegalArgumentException.class);
    }
}
