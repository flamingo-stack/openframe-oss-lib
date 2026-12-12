package com.openframe.security.access;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PermissionCatalogueTest {

    @Test
    void permissionConstantsAreExactlyTheCataloguePermissionsPlusOwner() throws IllegalAccessException {
        Set<String> constants = new HashSet<>();
        for (Field field : Permissions.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                String value = (String) field.get(null);
                assertThat(value).as("constant %s", field.getName()).isEqualTo(field.getName());
                constants.add(value);
            }
        }
        Set<String> expected = new HashSet<>();
        for (Area area : Area.values()) {
            for (Level level : area.allowedLevels()) {
                if (level != Level.NONE) {
                    expected.add(area.permission(level));
                }
            }
        }
        expected.add(Permissions.OWNER);

        assertThat(constants).isEqualTo(expected);
        assertThat(Area.values()).hasSize(20);
    }

    @Test
    void unattendedAccessAndTimeApprovalHaveNoViewLevel() {
        assertThat(Area.UNATTENDED_ACCESS.allows(Level.VIEW)).isFalse();
        assertThat(Area.TIME_APPROVAL.allows(Level.VIEW)).isFalse();
        assertThatThrownBy(() -> AccessLevels.of(Map.of(Area.UNATTENDED_ACCESS, Level.VIEW)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Area.DEVICES.permission(Level.NONE)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @EnumSource(BuiltInRole.class)
    void everyBuiltInRoleMeetsItsDependencies(BuiltInRole role) {
        assertThat(LevelDependencies.unmet(role.templateLevels())).isEmpty();
    }

    @Test
    void builtInRolesHaveTheLevelsFromTheDesign() {
        AccessLevels technician = BuiltInRole.TECHNICIAN.templateLevels();
        assertThat(technician.level(Area.SCRIPT_RUNS)).isEqualTo(Level.MANAGE);
        assertThat(technician.level(Area.UNATTENDED_ACCESS)).isEqualTo(Level.MANAGE);
        assertThat(technician.level(Area.USERS_AND_ROLES)).isEqualTo(Level.VIEW);
        assertThat(technician.level(Area.TIME_APPROVAL)).isEqualTo(Level.NONE);
        assertThat(technician.level(Area.AUDIT_LOG)).isEqualTo(Level.NONE);
        assertThat(technician.level(Area.BILLING)).isEqualTo(Level.NONE);

        AccessLevels readOnly = BuiltInRole.READ_ONLY.templateLevels();
        assertThat(readOnly.level(Area.DEVICES)).isEqualTo(Level.VIEW);
        assertThat(readOnly.level(Area.AUDIT_LOG)).isEqualTo(Level.VIEW);
        assertThat(readOnly.level(Area.UNATTENDED_ACCESS)).isEqualTo(Level.NONE);
        assertThat(readOnly.level(Area.API_KEYS)).isEqualTo(Level.NONE);
        assertThat(readOnly.level(Area.BILLING)).isEqualTo(Level.NONE);
        assertThat(readOnly.asMap().values()).containsOnly(Level.VIEW);

        assertThat(BuiltInRole.ADMIN.templateLevels()).isEqualTo(AccessLevels.allManage());
        assertThat(BuiltInRole.OWNER.isLocked()).isTrue();
        assertThat(BuiltInRole.TECHNICIAN.isLocked()).isFalse();
        assertThat(BuiltInRole.byId("read-only")).contains(BuiltInRole.READ_ONLY);
        assertThat(BuiltInRole.byId("custom-1")).isEmpty();
    }

    @Test
    void raisingUnattendedAccessRaisesTheWholeChain() {
        AccessLevels raised = LevelDependencies.raiseRequired(
                AccessLevels.of(Map.of(Area.UNATTENDED_ACCESS, Level.MANAGE)));

        assertThat(raised.level(Area.REMOTE_SESSIONS)).isEqualTo(Level.MANAGE);
        assertThat(raised.level(Area.DEVICES)).isEqualTo(Level.VIEW);
        assertThat(LevelDependencies.unmet(raised)).isEmpty();
    }

    @Test
    void aRoleThatRunsScriptsOnDevicesItCannotSeeIsUnmet() {
        AccessLevels levels = AccessLevels.of(Map.of(Area.SCRIPT_RUNS, Level.MANAGE));

        assertThat(LevelDependencies.unmet(levels)).extracting(LevelDependencies.Dependency::requiredArea)
                .containsExactly(Area.DEVICES);
    }

    @Test
    void manageImpliesViewOnlyThroughTheHierarchy() {
        RoleHierarchy hierarchy = AccessRoleHierarchy.create();

        Set<String> reachable = names(hierarchy.getReachableGrantedAuthorities(
                AuthorityUtils.createAuthorityList(Permissions.DEVICES_MANAGE, Permissions.UNATTENDED_ACCESS_MANAGE)));
        assertThat(reachable).containsExactlyInAnyOrder(
                Permissions.DEVICES_MANAGE, Permissions.DEVICES_VIEW, Permissions.UNATTENDED_ACCESS_MANAGE);

        Set<String> viewOnly = names(hierarchy.getReachableGrantedAuthorities(
                AuthorityUtils.createAuthorityList(Permissions.TICKETS_VIEW)));
        assertThat(viewOnly).containsExactly(Permissions.TICKETS_VIEW);
    }

    @Test
    void accessListsOnlyTheLevelTheRoleSetsPlusTypeAndOwner() {
        Access technician = Access.staff(BuiltInRole.TECHNICIAN);
        assertThat(technician.authorities()).contains("STAFF", Permissions.DEVICES_MANAGE, Permissions.SETTINGS_VIEW)
                .doesNotContain(Permissions.DEVICES_VIEW, Permissions.BILLING_VIEW, Permissions.OWNER);

        assertThat(Access.staff(BuiltInRole.OWNER).authorities()).contains(Permissions.OWNER);
        assertThat(Access.staff(BuiltInRole.ADMIN).authorities()).doesNotContain(Permissions.OWNER);

        Access mingo = new Access(PrincipalType.MINGO, "technician", technician.levels(), CustomerScope.allCustomers());
        assertThat(mingo.authorities()).contains("MINGO", "STAFF");

        assertThat(Access.withoutRole(PrincipalType.DEVICE).authorities()).containsExactly("DEVICE");
    }

    @Test
    void grantRulesCompareLevelsAndCustomers() {
        assertThat(BuiltInRole.READ_ONLY.templateLevels().isWithin(BuiltInRole.ADMIN.templateLevels())).isTrue();
        assertThat(BuiltInRole.TECHNICIAN.templateLevels().isWithin(BuiltInRole.READ_ONLY.templateLevels())).isFalse();

        CustomerScope two = CustomerScope.of(Set.of("org-a", "org-b"));
        assertThat(CustomerScope.of(Set.of("org-a")).isWithin(two)).isTrue();
        assertThat(CustomerScope.of(Set.of("org-c")).isWithin(two)).isFalse();
        assertThat(CustomerScope.allCustomers().isWithin(two)).isFalse();
        assertThat(two.isWithin(CustomerScope.allCustomers())).isTrue();
        assertThat(two.includes("org-b")).isTrue();
        assertThat(two.includes("org-c")).isFalse();
    }

    private static Set<String> names(java.util.Collection<? extends GrantedAuthority> authorities) {
        return authorities.stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }
}
