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
        expected.add(Permissions.OWNERSHIP_TRANSFER);

        assertThat(constants).isEqualTo(expected);
        assertThat(Area.values()).hasSize(19);
    }

    @Test
    void unattendedAccessHasNoViewLevel() {
        assertThat(Area.UNATTENDED_ACCESS.canSet(Level.VIEW)).isFalse();
        assertThat(Area.values()).hasSize(19);
        assertThatThrownBy(() -> AccessLevels.of(Map.of(Area.UNATTENDED_ACCESS, Level.VIEW)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Area.DEVICES.permission(Level.NONE)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void auditLogHasNoneAndViewOnly() {
        assertThat(Area.AUDIT_LOG.allowedLevels()).containsExactly(Level.NONE, Level.VIEW);
        assertThat(Area.AUDIT_LOG.highestLevel()).isEqualTo(Level.VIEW);
        assertThat(Area.AUDIT_LOG.permission(Level.VIEW)).isEqualTo(Permissions.AUDIT_LOG_VIEW);
        assertThatThrownBy(() -> Area.AUDIT_LOG.permission(Level.MANAGE)).isInstanceOf(IllegalArgumentException.class);
        assertThat(AccessLevels.of(Map.of(Area.AUDIT_LOG, Level.VIEW)).level(Area.AUDIT_LOG)).isEqualTo(Level.VIEW);
        assertThat(AccessLevels.of(Map.of(Area.AUDIT_LOG, Level.NONE)).level(Area.AUDIT_LOG)).isEqualTo(Level.NONE);
        assertThatThrownBy(() -> AccessLevels.of(Map.of(Area.AUDIT_LOG, Level.MANAGE)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(AccessLevels.none().level(Area.AUDIT_LOG)).isEqualTo(Level.NONE);
    }

    @Test
    void atMost_lowersALevelAnAreaDoesNotHave() {
        assertThat(Area.AUDIT_LOG.atMost(Level.MANAGE)).isEqualTo(Level.VIEW);
        assertThat(Area.UNATTENDED_ACCESS.atMost(Level.VIEW)).isEqualTo(Level.NONE);
        assertThat(Area.DEVICES.atMost(Level.MANAGE)).isEqualTo(Level.MANAGE);
        assertThat(Area.DEVICES.atMost(Level.VIEW)).isEqualTo(Level.VIEW);
    }

    @ParameterizedTest
    @EnumSource(value = BuiltInRole.class, names = {"OWNER", "ADMIN"})
    void ownerAndAdminHoldEveryAreaAtItsHighestLevel(BuiltInRole role) {
        AccessLevels levels = role.getTemplateLevels();
        for (Area area : Area.values()) {
            Level expected = area == Area.AUDIT_LOG ? Level.VIEW : Level.MANAGE;
            assertThat(levels.level(area)).as("%s on %s", role, area).isEqualTo(expected);
        }
        assertThat(levels.permissions()).contains(Permissions.AUDIT_LOG_VIEW).doesNotContain("AUDIT_LOG_MANAGE");
    }

    @ParameterizedTest
    @EnumSource(BuiltInRole.class)
    void everyBuiltInRoleMeetsItsDependencies(BuiltInRole role) {
        assertThat(LevelDependencies.unmet(role.getTemplateLevels())).isEmpty();
    }

    @Test
    void technicianAndReadOnlyMatchDesignDoc55AreaByArea() {
        Map<Area, Level> technician = new java.util.EnumMap<>(Area.class);
        for (Area area : new Area[] {Area.DEVICES, Area.REMOTE_SESSIONS, Area.UNATTENDED_ACCESS, Area.SOFTWARE,
                Area.INCIDENTS, Area.SCRIPT_LIBRARY, Area.SCRIPT_RUNS, Area.MONITORING, Area.TICKETS,
                Area.TIME_ENTRIES, Area.KNOWLEDGE_BASE, Area.MINGO}) {
            technician.put(area, Level.MANAGE);
        }
        for (Area area : new Area[] {Area.CUSTOMERS, Area.CLOUD_TENANTS, Area.USERS_AND_ROLES, Area.API_KEYS,
                Area.SETTINGS}) {
            technician.put(area, Level.VIEW);
        }
        Map<Area, Level> readOnly = new java.util.EnumMap<>(Area.class);
        for (Area area : Area.values()) {
            if (area != Area.UNATTENDED_ACCESS && area != Area.API_KEYS
                    && area != Area.BILLING) {
                readOnly.put(area, Level.VIEW);
            }
        }

        assertThat(BuiltInRole.TECHNICIAN.getTemplateLevels().asMap()).isEqualTo(technician);
        assertThat(BuiltInRole.READ_ONLY.getTemplateLevels().asMap()).isEqualTo(readOnly);
    }

    @Test
    void builtInRolesHaveTheLevelsFromTheDesign() {
        AccessLevels technician = BuiltInRole.TECHNICIAN.getTemplateLevels();
        assertThat(technician.level(Area.SCRIPT_RUNS)).isEqualTo(Level.MANAGE);
        assertThat(technician.level(Area.UNATTENDED_ACCESS)).isEqualTo(Level.MANAGE);
        assertThat(technician.level(Area.USERS_AND_ROLES)).isEqualTo(Level.VIEW);
        assertThat(technician.level(Area.AUDIT_LOG)).isEqualTo(Level.NONE);
        assertThat(technician.level(Area.BILLING)).isEqualTo(Level.NONE);

        AccessLevels readOnly = BuiltInRole.READ_ONLY.getTemplateLevels();
        assertThat(readOnly.level(Area.DEVICES)).isEqualTo(Level.VIEW);
        assertThat(readOnly.level(Area.AUDIT_LOG)).isEqualTo(Level.VIEW);
        assertThat(readOnly.level(Area.UNATTENDED_ACCESS)).isEqualTo(Level.NONE);
        assertThat(readOnly.level(Area.API_KEYS)).isEqualTo(Level.NONE);
        assertThat(readOnly.level(Area.BILLING)).isEqualTo(Level.NONE);
        assertThat(readOnly.asMap().values()).containsOnly(Level.VIEW);

        assertThat(BuiltInRole.ADMIN.getTemplateLevels()).isEqualTo(AccessLevels.highest());
        assertThat(BuiltInRole.OWNER.isLocked()).isTrue();
        assertThat(BuiltInRole.TECHNICIAN.isLocked()).isFalse();
        assertThat(BuiltInRole.byId("READ_ONLY")).contains(BuiltInRole.READ_ONLY);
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
                .doesNotContain(Permissions.DEVICES_VIEW, Permissions.BILLING_VIEW, Permissions.OWNERSHIP_TRANSFER);

        assertThat(Access.staff(BuiltInRole.OWNER).authorities()).contains(Permissions.OWNERSHIP_TRANSFER);
        assertThat(Access.staff(BuiltInRole.ADMIN).authorities()).doesNotContain(Permissions.OWNERSHIP_TRANSFER);

        Access mingo = new Access.WithRole(PrincipalType.MINGO, "TECHNICIAN", technician.levels(), CustomerScope.allCustomers());
        assertThat(mingo.authorities()).contains("MINGO", "STAFF");

        assertThat(Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of("org-a"))).authorities()).containsExactly("DEVICE");
    }

    @Test
    void grantRulesCompareLevelsAndCustomers() {
        assertThat(BuiltInRole.READ_ONLY.getTemplateLevels().isWithin(BuiltInRole.ADMIN.getTemplateLevels())).isTrue();
        assertThat(BuiltInRole.TECHNICIAN.getTemplateLevels().isWithin(BuiltInRole.READ_ONLY.getTemplateLevels())).isFalse();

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
