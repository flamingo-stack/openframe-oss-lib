package com.openframe.security.access;

import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The value types: levels, scope, access and the authentication token.
 */
class AccessModelTest {

    private static final AuthPrincipal USER = AuthPrincipal.builder().id("user-1").tenantId("tenant-1").build();

    @Test
    void levelsAreOrdered() {
        assertThat(Level.MANAGE.covers(Level.VIEW)).isTrue();
        assertThat(Level.MANAGE.covers(Level.MANAGE)).isTrue();
        assertThat(Level.VIEW.covers(Level.MANAGE)).isFalse();
        assertThat(Level.NONE.covers(Level.NONE)).isTrue();
        assertThat(Level.NONE.covers(Level.VIEW)).isFalse();
        assertThat(Level.max(Level.VIEW, Level.MANAGE)).isEqualTo(Level.MANAGE);
        assertThat(Level.max(Level.MANAGE, Level.NONE)).isEqualTo(Level.MANAGE);
        assertThat(Level.max(Level.NONE, Level.VIEW)).isEqualTo(Level.VIEW);
    }

    @ParameterizedTest
    @EnumSource(Area.class)
    void everyAreaHasAGroupAndItsPermissionsFollowItsName(Area area) {
        assertThat(area.group()).isNotNull();
        assertThat(area.permission(Level.MANAGE)).isEqualTo(area.name() + "_MANAGE");
        if (area.allows(Level.VIEW)) {
            assertThat(area.allowedLevels()).isEqualTo(EnumSet.allOf(Level.class));
            assertThat(area.permission(Level.VIEW)).isEqualTo(area.name() + "_VIEW");
        } else {
            assertThat(area.allowedLevels()).containsExactlyInAnyOrder(Level.NONE, Level.MANAGE);
            assertThatThrownBy(() -> area.permission(Level.VIEW)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void areasAreGroupedAsTheNavigation() {
        assertThat(Area.UNATTENDED_ACCESS.group()).isEqualTo(Area.Group.DEVICES_AND_REMOTE);
        assertThat(Area.MONITORING.group()).isEqualTo(Area.Group.AUTOMATION);
        assertThat(Area.TIME_APPROVAL.group()).isEqualTo(Area.Group.SERVICE_DESK);
        assertThat(Area.AUDIT_LOG.group()).isEqualTo(Area.Group.COMPANY);
        assertThat(Area.MINGO.group()).isEqualTo(Area.Group.MINGO);
    }

    @Test
    void levelsDropNoneAndAnswerNoneForAnUnnamedArea() {
        AccessLevels levels = AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW, Area.BILLING, Level.NONE));

        assertThat(levels.asMap()).containsOnlyKeys(Area.DEVICES);
        assertThat(levels.level(Area.BILLING)).isEqualTo(Level.NONE);
        assertThat(levels.level(Area.TICKETS)).isEqualTo(Level.NONE);
        assertThat(levels.permissions()).containsExactly(Permissions.DEVICES_VIEW);
        assertThat(AccessLevels.none().permissions()).isEmpty();
        assertThat(AccessLevels.allManage().permissions()).hasSize(Area.values().length);
    }

    @Test
    void withReturnsACopyAndKeepsTheOriginal() {
        AccessLevels original = AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW));

        AccessLevels raised = original.with(Area.DEVICES, Level.MANAGE);
        AccessLevels removed = original.with(Area.DEVICES, Level.NONE);

        assertThat(raised.level(Area.DEVICES)).isEqualTo(Level.MANAGE);
        assertThat(removed.asMap()).isEmpty();
        assertThat(original.level(Area.DEVICES)).isEqualTo(Level.VIEW);
        assertThatThrownBy(() -> original.with(Area.TIME_APPROVAL, Level.VIEW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> original.asMap().put(Area.BILLING, Level.MANAGE))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void levelsAreEqualByContent() {
        AccessLevels a = AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW));
        AccessLevels b = AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW, Area.BILLING, Level.NONE));

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b).hasToString(b.toString());
        assertThat(a).isNotEqualTo(AccessLevels.none()).isNotEqualTo("DEVICES_VIEW");
    }

    @Test
    void isWithinComparesEveryAreaAndIsTrueForNothing() {
        AccessLevels mine = AccessLevels.of(Map.of(Area.DEVICES, Level.MANAGE, Area.TICKETS, Level.VIEW));

        assertThat(AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW)).isWithin(mine)).isTrue();
        assertThat(AccessLevels.of(Map.of(Area.TICKETS, Level.MANAGE)).isWithin(mine)).isFalse();
        assertThat(AccessLevels.of(Map.of(Area.BILLING, Level.VIEW)).isWithin(mine)).isFalse();
        assertThat(AccessLevels.none().isWithin(AccessLevels.none())).isTrue();
        assertThat(mine.isWithin(mine)).isTrue();
    }

    @Test
    void anEmptyCustomerListMeansNoCustomersYet() {
        CustomerScope none = CustomerScope.of(Set.of());

        assertThat(none.all()).isFalse();
        assertThat(none.includes("org-a")).isFalse();
        assertThat(none.isWithin(CustomerScope.of(Set.of("org-a")))).isTrue();
        assertThat(CustomerScope.allCustomers().includes("anything")).isTrue();
        assertThat(CustomerScope.allCustomers().isWithin(CustomerScope.allCustomers())).isTrue();
    }

    @Test
    void allCustomersIgnoresAnyListAndAListIsCopied() {
        assertThat(new CustomerScope(true, Set.of("org-a")).organizationIds()).isEmpty();

        Set<String> ids = new java.util.HashSet<>(Set.of("org-a"));
        CustomerScope scope = CustomerScope.of(ids);
        ids.add("org-b");

        assertThat(scope.organizationIds()).containsExactly("org-a");
    }

    @Test
    void accessKnowsOwnerAndAdmin() {
        assertThat(Access.staff(BuiltInRole.OWNER).isOwner()).isTrue();
        assertThat(Access.staff(BuiltInRole.OWNER).isAdmin()).isTrue();
        assertThat(Access.staff(BuiltInRole.ADMIN).isOwner()).isFalse();
        assertThat(Access.staff(BuiltInRole.ADMIN).isAdmin()).isTrue();
        assertThat(Access.staff(BuiltInRole.TECHNICIAN).isAdmin()).isFalse();
        assertThat(Access.withoutRole(PrincipalType.SYSTEM).isAdmin()).isFalse();
        assertThat(Access.withoutRole(PrincipalType.SYSTEM).roleId()).isNull();

        Access technician = Access.staff(BuiltInRole.TECHNICIAN);
        assertThat(technician.has(Area.DEVICES, Level.VIEW)).isTrue();
        assertThat(technician.has(Area.BILLING, Level.VIEW)).isFalse();
        assertThat(technician.scope().all()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(PrincipalType.class)
    void everyTypeIsItsOwnAuthority(PrincipalType type) {
        assertThat(type.authority()).isEqualTo(type.name());
        assertThat(Access.withoutRole(type).authorities()).contains(type.name());
    }

    @Test
    void accessRequiresTypeLevelsAndScope() {
        assertThatThrownBy(() -> new Access(null, "admin", AccessLevels.none(), CustomerScope.allCustomers()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Access(PrincipalType.STAFF, "admin", null, CustomerScope.allCustomers()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Access(PrincipalType.STAFF, "admin", AccessLevels.none(), null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void authenticationCarriesThePrincipalTheAccessAndItsAuthorities() {
        Object token = new Object();
        AccessAuthentication authentication =
                new AccessAuthentication(USER, token, Access.staff(BuiltInRole.READ_ONLY));

        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo("user-1");
        assertThat(authentication.getPrincipal()).isSameAs(USER);
        assertThat(authentication.getCredentials()).isSameAs(token);
        assertThat(authentication.getAccess().roleId()).isEqualTo("read-only");
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrderElementsOf(Access.staff(BuiltInRole.READ_ONLY).authorities());
    }

    @Test
    void authenticationIsEqualByPrincipalAndAccess() {
        AccessAuthentication a = new AccessAuthentication(USER, null, Access.staff(BuiltInRole.ADMIN));
        AccessAuthentication b = new AccessAuthentication(USER, null, Access.staff(BuiltInRole.ADMIN));
        AccessAuthentication other = new AccessAuthentication(USER, null, Access.staff(BuiltInRole.TECHNICIAN));
        AuthPrincipal otherUser = AuthPrincipal.builder().id("user-2").tenantId("tenant-1").build();

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(other);
        assertThat(a).isNotEqualTo(new AccessAuthentication(otherUser, null, Access.staff(BuiltInRole.ADMIN)));
        assertThat(a).isNotEqualTo("user-1");
    }

    @Test
    void authenticationRefusesAMissingPrincipalOrAccess() {
        assertThatThrownBy(() -> new AccessAuthentication(null, null, Access.staff(BuiltInRole.ADMIN)))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AccessAuthentication(USER, null, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void theHierarchyLeavesTodaysAuthoritiesAlone() {
        RoleHierarchy hierarchy = AccessRoleHierarchy.create();

        assertThat(hierarchy.getReachableGrantedAuthorities(
                AuthorityUtils.createAuthorityList("ADMIN", "OWNER", "AGENT", "ROLE_ADMIN", "SCOPE_openid")))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ADMIN", "OWNER", "AGENT", "ROLE_ADMIN", "SCOPE_openid");
    }

    @Test
    void raiseRequiredLeavesAValidRoleUntouched() {
        AccessLevels technician = BuiltInRole.TECHNICIAN.templateLevels();

        assertThat(LevelDependencies.raiseRequired(technician)).isEqualTo(technician);
        assertThat(LevelDependencies.raiseRequired(AccessLevels.none())).isEqualTo(AccessLevels.none());
    }

    @Test
    void everyDependencyIsRaisedFromNothing() {
        for (LevelDependencies.Dependency dependency : LevelDependencies.ALL) {
            AccessLevels raised = LevelDependencies.raiseRequired(
                    AccessLevels.of(Map.of(dependency.area(), dependency.level())));

            assertThat(raised.has(dependency.requiredArea(), dependency.requiredLevel()))
                    .as("%s", dependency).isTrue();
            assertThat(LevelDependencies.unmet(raised)).as("%s", dependency).isEmpty();
        }
        assertThat(LevelDependencies.ALL).hasSize(7);
    }

    @Test
    void raisingKeepsAHigherLevelAlreadySet() {
        AccessLevels levels = AccessLevels.of(Map.of(Area.SCRIPT_RUNS, Level.MANAGE, Area.DEVICES, Level.MANAGE));

        assertThat(LevelDependencies.raiseRequired(levels).level(Area.DEVICES)).isEqualTo(Level.MANAGE);
    }
}
