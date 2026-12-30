package com.openframe.security.access;

import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;

import java.util.EnumSet;
import java.util.List;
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
        assertThat(Level.MANAGE.isAtLeast(Level.VIEW)).isTrue();
        assertThat(Level.MANAGE.isAtLeast(Level.MANAGE)).isTrue();
        assertThat(Level.VIEW.isAtLeast(Level.MANAGE)).isFalse();
        assertThat(Level.NONE.isAtLeast(Level.NONE)).isTrue();
        assertThat(Level.NONE.isAtLeast(Level.VIEW)).isFalse();
        assertThat(Level.max(Level.VIEW, Level.MANAGE)).isEqualTo(Level.MANAGE);
        assertThat(Level.max(Level.MANAGE, Level.NONE)).isEqualTo(Level.MANAGE);
        assertThat(Level.max(Level.NONE, Level.VIEW)).isEqualTo(Level.VIEW);
    }

    @ParameterizedTest
    @EnumSource(Area.class)
    void everyAreaHasAGroupAndItsPermissionsFollowItsName(Area area) {
        assertThat(area.getGroup()).isNotNull();
        assertThat(area.allowedLevels()).contains(Level.NONE);
        for (Level level : EnumSet.of(Level.VIEW, Level.MANAGE)) {
            if (area.canSet(level)) {
                assertThat(area.permission(level)).isEqualTo(area.name() + "_" + level.name());
            } else {
                assertThatThrownBy(() -> area.permission(level)).isInstanceOf(IllegalArgumentException.class);
            }
        }
        Set<Level> expected = switch (area) {
            case UNATTENDED_ACCESS -> EnumSet.of(Level.NONE, Level.MANAGE);
            case AUDIT_LOG -> EnumSet.of(Level.NONE, Level.VIEW);
            default -> EnumSet.allOf(Level.class);
        };
        assertThat(area.allowedLevels()).isEqualTo(expected);
    }

    @Test
    void areasAreGroupedAsTheNavigation() {
        assertThat(Area.UNATTENDED_ACCESS.getGroup()).isEqualTo(Area.Group.DEVICES_AND_REMOTE);
        assertThat(Area.MONITORING.getGroup()).isEqualTo(Area.Group.AUTOMATION);
        assertThat(Area.TIME_ENTRIES.getGroup()).isEqualTo(Area.Group.SERVICE_DESK);
        assertThat(Area.AUDIT_LOG.getGroup()).isEqualTo(Area.Group.COMPANY);
        assertThat(Area.MINGO.getGroup()).isEqualTo(Area.Group.MINGO);
    }

    @Test
    void levelsDropNoneAndAnswerNoneForAnUnnamedArea() {
        AccessLevels levels = AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW, Area.BILLING, Level.NONE));

        assertThat(levels.asMap()).containsOnlyKeys(Area.DEVICES);
        assertThat(levels.level(Area.BILLING)).isEqualTo(Level.NONE);
        assertThat(levels.level(Area.TICKETS)).isEqualTo(Level.NONE);
        assertThat(levels.permissions()).containsExactly(Permissions.DEVICES_VIEW);
        assertThat(AccessLevels.none().permissions()).isEmpty();
        assertThat(AccessLevels.highest().permissions()).hasSize(Area.values().length);
    }

    @Test
    void withReturnsACopyAndKeepsTheOriginal() {
        AccessLevels original = AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW));

        AccessLevels raised = original.with(Area.DEVICES, Level.MANAGE);
        AccessLevels removed = original.with(Area.DEVICES, Level.NONE);

        assertThat(raised.level(Area.DEVICES)).isEqualTo(Level.MANAGE);
        assertThat(removed.asMap()).isEmpty();
        assertThat(original.level(Area.DEVICES)).isEqualTo(Level.VIEW);
        assertThatThrownBy(() -> original.with(Area.UNATTENDED_ACCESS, Level.VIEW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> original.asMap().put(Area.BILLING, Level.MANAGE))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void withChangesOneAreaOfARoleAndKeepsEveryOther() {
        AccessLevels technician = BuiltInRole.TECHNICIAN.getTemplateLevels();

        AccessLevels changed = technician.with(Area.BILLING, Level.VIEW);

        assertThat(changed.level(Area.BILLING)).isEqualTo(Level.VIEW);
        for (Area area : Area.values()) {
            if (area != Area.BILLING) {
                assertThat(changed.level(area)).as("%s", area).isEqualTo(technician.level(area));
            }
        }
        assertThat(technician.level(Area.BILLING)).isEqualTo(Level.NONE);
    }

    @Test
    void differentLevelsHashAndPrintDifferently() {
        AccessLevels view = AccessLevels.of(Map.of(Area.DEVICES, Level.VIEW));
        AccessLevels manage = AccessLevels.of(Map.of(Area.DEVICES, Level.MANAGE));

        assertThat(view.hashCode()).isNotEqualTo(manage.hashCode());
        assertThat(view.toString()).contains("DEVICES", "VIEW");
        assertThat(new AccessAuthentication(USER, null, Access.staff(BuiltInRole.ADMIN)).hashCode())
                .isNotEqualTo(new AccessAuthentication(USER, null, Access.staff(BuiltInRole.READ_ONLY)).hashCode());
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
        assertThat(Access.system()).isInstanceOf(Access.Roleless.class);
        assertThat(Access.system().levels()).isEqualTo(AccessLevels.none());
        assertThat(Access.system().authorities()).containsExactly("SYSTEM");
        assertThat(Access.system().scope().all()).isTrue();

        Access technician = Access.staff(BuiltInRole.TECHNICIAN);
        assertThat(technician.has(Area.DEVICES, Level.VIEW)).isTrue();
        assertThat(technician.has(Area.BILLING, Level.VIEW)).isFalse();
        assertThat(technician.scope().all()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(PrincipalType.class)
    void everyTypeIsItsOwnAuthority(PrincipalType type) {
        assertThat(type.authority()).isEqualTo(type.name());
        Access access = switch (type) {
            case DEVICE, FAE, SYSTEM -> Access.withoutRole(type, CustomerScope.of(Set.of("org-a")));
            case STAFF, MINGO, API_KEY -> new Access.WithRole(type, "READ_ONLY", BuiltInRole.READ_ONLY.getTemplateLevels(),
                    CustomerScope.of(Set.of("org-a")));
        };
        assertThat(access.authorities()).contains(type.name());
    }

    @Test
    void rolelessAccessRequiresTypeAndScope() {
        assertThatThrownBy(() -> new Access.Roleless(null, CustomerScope.allCustomers()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Access.Roleless(PrincipalType.DEVICE, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void accessRequiresTypeLevelsAndScope() {
        assertThatThrownBy(() -> new Access.WithRole(null, "ADMIN", AccessLevels.none(), CustomerScope.allCustomers()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Access.WithRole(PrincipalType.STAFF, "ADMIN", null, CustomerScope.allCustomers()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Access.WithRole(PrincipalType.STAFF, "ADMIN", AccessLevels.highest(), null))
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
        assertThat(authentication.getAccess()).isEqualTo(Access.staff(BuiltInRole.READ_ONLY));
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
    void theHierarchyLeavesPrefixedRolesAndScopesAlone() {
        RoleHierarchy hierarchy = AccessRoleHierarchy.create();

        assertThat(hierarchy.getReachableGrantedAuthorities(
                AuthorityUtils.createAuthorityList("ROLE_ADMIN", "ROLE_OWNER", "SCOPE_openid")))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_OWNER", "SCOPE_openid");
    }

    @Test
    void raiseRequiredLeavesAValidRoleUntouched() {
        AccessLevels technician = BuiltInRole.TECHNICIAN.getTemplateLevels();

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
        assertThat(LevelDependencies.ALL).hasSize(6);
    }

    @Test
    void raisingKeepsAHigherLevelAlreadySet() {
        AccessLevels levels = AccessLevels.of(Map.of(Area.SCRIPT_RUNS, Level.MANAGE, Area.DEVICES, Level.MANAGE));

        assertThat(LevelDependencies.raiseRequired(levels).level(Area.DEVICES)).isEqualTo(Level.MANAGE);
    }

    @Test
    void accessRefusesARoleThatDoesNotFitTheType() {
        CustomerScope one = CustomerScope.of(Set.of("org-a"));
        AccessLevels all = AccessLevels.highest();

        assertThatThrownBy(() -> new Access.WithRole(PrincipalType.DEVICE, "OWNER", all, CustomerScope.allCustomers()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Access.WithRole(PrincipalType.FAE, "READ_ONLY",
                BuiltInRole.READ_ONLY.getTemplateLevels(), one))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Access.WithRole(PrincipalType.STAFF, null, AccessLevels.none(), one))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Access.WithRole(PrincipalType.API_KEY, " ", AccessLevels.none(), one))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Access.withoutRole(PrincipalType.STAFF, one))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ownerAndAdminAlwaysHaveEverythingAndOnlyAPersonIsOwner() {
        CustomerScope one = CustomerScope.of(Set.of("org-a"));

        assertThatThrownBy(() -> new Access.WithRole(PrincipalType.STAFF, "ADMIN", AccessLevels.none(),
                CustomerScope.allCustomers())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Access.WithRole(PrincipalType.STAFF, "OWNER", AccessLevels.highest(), one))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Access.WithRole(PrincipalType.API_KEY, "OWNER", AccessLevels.highest(),
                CustomerScope.allCustomers())).isInstanceOf(IllegalArgumentException.class);

        Access.WithRole adminKey = new Access.WithRole(PrincipalType.API_KEY, "ADMIN", AccessLevels.highest(),
                CustomerScope.allCustomers());
        assertThat(adminKey.isAdmin()).isTrue();
        assertThat(adminKey.authorities()).doesNotContain(Permissions.OWNERSHIP_TRANSFER);
        Access.WithRole mingoOwner = new Access.WithRole(PrincipalType.MINGO, "OWNER", AccessLevels.highest(),
                CustomerScope.allCustomers());
        assertThat(mingoOwner.authorities()).contains("STAFF", "MINGO").doesNotContain(Permissions.OWNERSHIP_TRANSFER);
        assertThat(mingoOwner.isOwner()).isTrue();
    }

    @Test
    void aCustomRoleIdIsNeverMistakenForABuiltInOne() {
        assertThat(BuiltInRole.byId("owner")).isEmpty();
        assertThat(BuiltInRole.byId(null)).isEmpty();
        Access.WithRole custom = new Access.WithRole(PrincipalType.STAFF, "6753a1f0c2b4e8a9d1f0e2c3", AccessLevels.none(),
                CustomerScope.of(Set.of()));
        assertThat(custom.isAdmin()).isFalse();
        assertThat(custom.authorities()).containsExactly("STAFF");
    }

    @Test
    void aMissingLevelOrAreaIsRefused() {
        Map<Area, Level> missingLevel = new java.util.EnumMap<>(Area.class);
        missingLevel.put(Area.DEVICES, null);
        Map<Area, Level> missingArea = new java.util.HashMap<>();
        missingArea.put(null, Level.VIEW);

        assertThatThrownBy(() -> AccessLevels.of(missingLevel)).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("DEVICES");
        assertThatThrownBy(() -> AccessLevels.of(missingArea)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void anAuthenticationWithoutAPrincipalIdIsRefused() {
        AuthPrincipal noId = AuthPrincipal.builder().tenantId("tenant-1").build();

        AuthPrincipal blankId = AuthPrincipal.builder().id(" ").tenantId("tenant-1").build();

        assertThatThrownBy(() -> new AccessAuthentication(noId, null, Access.staff(BuiltInRole.ADMIN)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccessAuthentication(blankId, null, Access.staff(BuiltInRole.ADMIN)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theAuthenticationSurvivesJavaSerializationWithoutItsCredentials() throws Exception {
        Access access = new Access.WithRole(PrincipalType.STAFF, "TECHNICIAN", BuiltInRole.TECHNICIAN.getTemplateLevels(),
                CustomerScope.of(Set.of("org-a", "org-b")));
        AccessAuthentication original = new AccessAuthentication(USER, "token", access);

        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
            out.writeObject(original);
        }
        AccessAuthentication copy;
        try (java.io.ObjectInputStream in = new java.io.ObjectInputStream(
                new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            copy = (AccessAuthentication) in.readObject();
        }

        assertThat(copy.getAccess()).isEqualTo(access);
        assertThat(copy.getPrincipal()).isEqualTo(USER);
        assertThat(copy.getAuthorities()).isEqualTo(original.getAuthorities());
        assertThat(copy.getCredentials()).isNull();
    }

    @Test
    void legacyAuthoritiesStayNextToTheCatalogueOnesDuringTheMigration() {
        AccessAuthentication authentication = new AccessAuthentication(USER, null, Access.staff(BuiltInRole.OWNER),
                List.of("ADMIN", "OWNER"));

        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .contains("ADMIN", "OWNER", Permissions.DEVICES_MANAGE, Permissions.OWNERSHIP_TRANSFER, "STAFF")
                .doesNotHaveDuplicates();
    }

    @Test
    void withoutLegacyAuthoritiesOnlyTheCatalogueOnesAreHeld() {
        AccessAuthentication authentication = new AccessAuthentication(USER, null, Access.staff(BuiltInRole.ADMIN));

        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .doesNotContain("ADMIN", "OWNER", "AGENT");
    }

    @Test
    void onlyAdminOwnerAndAgentPassAsLegacyAuthorities() {
        Access admin = Access.staff(BuiltInRole.ADMIN);

        assertThatThrownBy(() -> new AccessAuthentication(USER, null, admin, List.of("ADMIN", Permissions.DEVICES_MANAGE)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(Permissions.DEVICES_MANAGE);
        assertThatThrownBy(() -> new AccessAuthentication(USER, null, admin, List.of(Permissions.OWNERSHIP_TRANSFER)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new AccessAuthentication(USER, null, admin, List.of("ADMIN", "OWNER", "AGENT")).getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .contains("ADMIN", "OWNER", "AGENT");
    }

    @Test
    void nullLegacyAuthoritiesAreRefused() {
        assertThatThrownBy(() -> new AccessAuthentication(USER, null, Access.staff(BuiltInRole.ADMIN), null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("legacyAuthorities");
    }

    @Test
    void aDeserializedCopyKeepsItsLegacyAuthoritiesAndRebuildsTheRest() throws Exception {
        AccessAuthentication original = new AccessAuthentication(USER, "token", Access.staff(BuiltInRole.ADMIN),
                List.of("ADMIN"));

        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
            out.writeObject(original);
        }
        AccessAuthentication copy;
        try (java.io.ObjectInputStream in = new java.io.ObjectInputStream(
                new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            copy = (AccessAuthentication) in.readObject();
        }

        assertThat(copy.getAuthorities()).isEqualTo(original.getAuthorities());
        assertThat(copy.isAuthenticated()).isTrue();
        assertThat(copy).isEqualTo(new AccessAuthentication(USER, null, Access.staff(BuiltInRole.ADMIN),
                List.of("ADMIN")));
    }

    @Test
    void authenticationsDifferingOnlyInCustomersAreNotEqual() {
        AccessLevels levels = BuiltInRole.READ_ONLY.getTemplateLevels();
        AccessAuthentication a = new AccessAuthentication(USER, null,
                new Access.WithRole(PrincipalType.STAFF, "READ_ONLY", levels, CustomerScope.of(Set.of("org-a"))));
        AccessAuthentication b = new AccessAuthentication(USER, null,
                new Access.WithRole(PrincipalType.STAFF, "READ_ONLY", levels, CustomerScope.of(Set.of("org-b"))));

        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void aTamperedSessionWithAnImpossibleLevelIsLoweredNeverWidened() throws Exception {
        AccessLevels levels = AccessLevels.of(Map.of(Area.UNATTENDED_ACCESS, Level.MANAGE));
        java.lang.reflect.Field field = AccessLevels.class.getDeclaredField("levels");
        field.setAccessible(true);
        Map<Area, Level> tampered = new java.util.EnumMap<>(Area.class);
        tampered.put(Area.UNATTENDED_ACCESS, Level.VIEW);
        field.set(levels, tampered);

        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
            out.writeObject(levels);
        }

        AccessLevels copy;
        try (java.io.ObjectInputStream in = new java.io.ObjectInputStream(
                new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            copy = (AccessLevels) in.readObject();
        }

        // lowered to the highest level the area has below it, never kept and never widened
        assertThat(copy.level(Area.UNATTENDED_ACCESS)).isEqualTo(Level.NONE);
        assertThat(copy).isEqualTo(AccessLevels.none());
    }

    @Test
    void anOwnerSessionFromBeforeAuditLogStoppedAtViewStillDeserializes() throws Exception {
        AccessLevels levels = AccessLevels.highest();
        java.lang.reflect.Field field = AccessLevels.class.getDeclaredField("levels");
        field.setAccessible(true);
        Map<Area, Level> before = new java.util.EnumMap<>(Area.class);
        for (Area area : Area.values()) {
            before.put(area, Level.MANAGE);
        }
        field.set(levels, before);

        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
            out.writeObject(levels);
        }
        AccessLevels copy;
        try (java.io.ObjectInputStream in = new java.io.ObjectInputStream(
                new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            copy = (AccessLevels) in.readObject();
        }

        assertThat(copy).isEqualTo(BuiltInRole.OWNER.getTemplateLevels());
        assertThat(copy.level(Area.AUDIT_LOG)).isEqualTo(Level.VIEW);
        assertThat(new Access.WithRole(PrincipalType.STAFF, "OWNER", copy, CustomerScope.allCustomers()))
                .isEqualTo(Access.staff(BuiltInRole.OWNER));
    }
}
