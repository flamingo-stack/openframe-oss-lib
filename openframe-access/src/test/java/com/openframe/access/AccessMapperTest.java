package com.openframe.access;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.Role;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessMapperTest {

    private static final String TENANT = "tenant-a";
    private static final String CUSTOM_ID = "6753a1f0c2b4e8a9d1f0e2c3";

    private final Map<String, Role> custom = new HashMap<>();
    private final Map<String, Role> overrides = new HashMap<>();
    private final RoleLookup roles = new RoleLookup() {
        @Override
        public Optional<Role> byId(String tenantId, String roleId) {
            return Optional.ofNullable(custom.get(tenantId + "/" + roleId));
        }

        @Override
        public Optional<Role> overrideOf(String tenantId, String builtInRoleId) {
            return Optional.ofNullable(overrides.get(tenantId + "/" + builtInRoleId));
        }
    };

    @Test
    void aPersonWithoutAnAssignmentKeepsTodaysAccess() {
        Access.WithRole admin = AccessMapper.forUser(PrincipalType.STAFF, user(null, UserRole.ADMIN), roles);
        Access.WithRole owner = AccessMapper.forUser(PrincipalType.STAFF, user(null, UserRole.OWNER), roles);
        Access.WithRole noRoles = AccessMapper.forUser(PrincipalType.STAFF, user(null), roles);

        assertThat(admin).isEqualTo(Access.staff(BuiltInRole.ADMIN));
        assertThat(owner).isEqualTo(Access.staff(BuiltInRole.OWNER));
        assertThat(noRoles).isEqualTo(AccessMapper.noAccess(PrincipalType.STAFF));
    }

    @Test
    void aPersonWithNeitherAnAssignmentNorALegacyRoleGetsNothing() {
        User neither = user(null);
        neither.setRoles(null);

        Access.WithRole access = AccessMapper.forUser(PrincipalType.STAFF, neither, roles);

        assertThat(access.levels()).isEqualTo(AccessLevels.none());
        assertThat(access.scope()).isEqualTo(CustomerScope.of(Set.of()));
        assertThat(access.authorities()).containsExactly(PrincipalType.STAFF.authority());
    }

    @Test
    void anAssignmentWithoutARoleGetsNothing() {
        User blankRole = user(assignment(" ", null), UserRole.ADMIN);

        Access.WithRole access = AccessMapper.forUser(PrincipalType.STAFF, blankRole, roles);

        assertThat(access).isEqualTo(AccessMapper.noAccess(PrincipalType.STAFF));
    }

    @Test
    void mingoActsWithThePersonsRole() {
        Access.WithRole mingo = AccessMapper.forUser(PrincipalType.MINGO, user(assignment("TECHNICIAN", null)), roles);

        assertThat(mingo.type()).isEqualTo(PrincipalType.MINGO);
        assertThat(mingo.levels()).isEqualTo(BuiltInRole.TECHNICIAN.getTemplateLevels());
    }

    @Test
    void aPersonWhoIsNotActiveIsRefused() {
        User removed = user(null, UserRole.ADMIN);
        removed.setStatus(UserStatus.DELETED);

        assertThatThrownBy(() -> AccessMapper.forUser(PrincipalType.STAFF, removed, roles))
                .isInstanceOf(AccessRefusedException.class);
    }

    @Test
    void anUneditedBuiltInRoleUsesItsTemplateAndTheStoredCustomers() {
        Access.WithRole technician = AccessMapper.forUser(PrincipalType.STAFF,
                user(assignment("TECHNICIAN", organizations("org-1"))), roles);

        assertThat(technician.roleId()).isEqualTo("TECHNICIAN");
        // decision 2: named customers leave Monitoring at none
        assertThat(technician.levels())
                .isEqualTo(BuiltInRole.TECHNICIAN.getTemplateLevels().with(Area.MONITORING, Level.NONE));
        assertThat(technician.scope()).isEqualTo(CustomerScope.of(Set.of("org-1")));
    }

    @Test
    void anEditedBuiltInRoleOverlaysTheTemplateAndSkipsWhatTheLibDoesNotKnow() {
        overrides.put(TENANT + "/TECHNICIAN", role(Map.of("BILLING", "VIEW", "DEVICES", "VIEW",
                "SOMETHING_NEW", "MANAGE", "TICKETS", "EVERYTHING", "UNATTENDED_ACCESS", "VIEW")));

        AccessLevels levels = AccessMapper.levelsOf(TENANT, "TECHNICIAN", roles);

        assertThat(levels.level(Area.BILLING)).isEqualTo(Level.VIEW);
        assertThat(levels.level(Area.DEVICES)).isEqualTo(Level.VIEW);
        assertThat(levels.level(Area.TICKETS)).isEqualTo(Level.MANAGE);
        assertThat(levels.level(Area.UNATTENDED_ACCESS)).isEqualTo(Level.MANAGE);
        assertThat(levels.level(Area.SCRIPT_RUNS)).isEqualTo(Level.MANAGE);
    }

    @Test
    void auditLog_storedViewIsView_storedManageReadsAsView_absentIsNone() {
        custom.put(TENANT + "/" + CUSTOM_ID, role(Map.of("AUDIT_LOG", "MANAGE", "TICKETS", "MANAGE")));
        custom.put(TENANT + "/viewer", role(Map.of("AUDIT_LOG", "VIEW")));
        custom.put(TENANT + "/silent", role(Map.of("TICKETS", "VIEW")));

        assertThat(AccessMapper.levelsOf(TENANT, CUSTOM_ID, roles).asMap())
                .isEqualTo(Map.of(Area.AUDIT_LOG, Level.VIEW, Area.TICKETS, Level.MANAGE));
        assertThat(AccessMapper.levelsOf(TENANT, "viewer", roles).level(Area.AUDIT_LOG)).isEqualTo(Level.VIEW);
        assertThat(AccessMapper.levelsOf(TENANT, "silent", roles).level(Area.AUDIT_LOG)).isEqualTo(Level.NONE);
    }

    @Test
    void aCustomRoleHasOnlyItsStoredLevels() {
        custom.put(TENANT + "/" + CUSTOM_ID, role(Map.of("TICKETS", "MANAGE")));

        Access.WithRole helpdesk = AccessMapper.forUser(PrincipalType.STAFF, user(assignment(CUSTOM_ID, null)), roles);

        assertThat(helpdesk.levels().asMap()).isEqualTo(Map.of(Area.TICKETS, Level.MANAGE));
        assertThat(helpdesk.scope().all()).isTrue();
    }

    @Test
    void aRoleThatDoesNotExistGrantsNothingButDoesNotSignThePersonOut() {
        Access.WithRole access = AccessMapper.forUser(PrincipalType.STAFF, user(assignment(CUSTOM_ID, null)), roles);

        assertThat(access.levels()).isEqualTo(AccessLevels.none());
        assertThat(access.authorities()).containsExactly(PrincipalType.STAFF.authority());
    }

    @Test
    void ownerAndAdminAlwaysGetEveryCustomerWhateverIsStored() {
        Access.WithRole admin = AccessMapper.forUser(PrincipalType.STAFF,
                user(assignment("ADMIN", organizations("org-1"))), roles);

        assertThat(admin).isEqualTo(Access.staff(BuiltInRole.ADMIN));
    }

    @Test
    void storedLevelsWithoutAMapKeepTheBase() {
        assertThat(AccessMapper.parse(null, AccessLevels.none())).isEqualTo(AccessLevels.none());
    }

    @Test
    void scopeIsEveryCustomerUnlessOrganizationsAreListed() {
        assertThat(AccessMapper.scopeOf(null).all()).isTrue();
        assertThat(AccessMapper.scopeOf(ScopeAssignment.allCustomers()).all()).isTrue();
        assertThat(AccessMapper.scopeOf(ScopeAssignment.builder().build()).all()).isTrue();
        assertThat(AccessMapper.scopeOf(organizations()).organizationIds()).isEmpty();
        assertThat(AccessMapper.scopeOf(organizations()).all()).isFalse();
    }

    @Test
    void aKeyWithoutItsOwnAssignmentActsAsItsOwnerAndNeverAsOwner() {
        Access.WithRole adminKey = AccessMapper.forApiKey(key(null), user(null, UserRole.ADMIN), roles);
        Access.WithRole ownerKey = AccessMapper.forApiKey(key(null), user(null, UserRole.OWNER), roles);
        Access.WithRole technicianKey = AccessMapper.forApiKey(key(null),
                user(assignment("TECHNICIAN", organizations("org-1"))), roles);

        assertThat(adminKey.type()).isEqualTo(PrincipalType.API_KEY);
        assertThat(adminKey.roleId()).isEqualTo("ADMIN");
        assertThat(ownerKey.roleId()).isEqualTo("ADMIN");
        assertThat(ownerKey.authorities()).doesNotContain(Permissions.OWNERSHIP_TRANSFER);
        assertThat(technicianKey.roleId()).isEqualTo("TECHNICIAN");
        assertThat(technicianKey.scope()).isEqualTo(CustomerScope.of(Set.of("org-1")));
    }

    @Test
    void aKeyStoredWithTheOwnerRoleGetsAdmin() {
        Access.WithRole key = AccessMapper.forApiKey(key(assignment("OWNER", null)), user(null, UserRole.OWNER), roles);

        assertThat(key.roleId()).isEqualTo("ADMIN");
    }

    @Test
    void aKeyWithinItsOwnerIsAllowed() {
        Access.WithRole key = AccessMapper.forApiKey(key(assignment("TECHNICIAN", organizations("org-1"))),
                user(assignment("TECHNICIAN", organizations("org-1", "org-2"))), roles);

        assertThat(key.roleId()).isEqualTo("TECHNICIAN");
        assertThat(key.scope()).isEqualTo(CustomerScope.of(Set.of("org-1")));
    }

    @Test
    void aKeyWiderThanItsOwnerIsRefused() {
        User technician = user(assignment("TECHNICIAN", organizations("org-1")));

        assertThatThrownBy(() -> AccessMapper.forApiKey(key(assignment("READ_ONLY", organizations("org-1"))),
                technician, roles))
                .as("Read-only sees the audit log, which a Technician does not")
                .isInstanceOf(AccessRefusedException.class);

        assertThatThrownBy(() -> AccessMapper.forApiKey(key(assignment("ADMIN", null)), technician, roles))
                .isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> AccessMapper.forApiKey(key(assignment("TECHNICIAN", organizations("org-2"))),
                technician, roles))
                .isInstanceOf(AccessRefusedException.class);
    }

    @Test
    void aDisabledKeyOrAKeyOfAnInactiveOwnerIsRefused() {
        ApiKey disabled = key(null);
        disabled.setEnabled(false);
        User removed = user(null, UserRole.ADMIN);
        removed.setStatus(UserStatus.DELETED);

        assertThatThrownBy(() -> AccessMapper.forApiKey(disabled, user(null, UserRole.ADMIN), roles))
                .isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> AccessMapper.forApiKey(key(null), removed, roles))
                .isInstanceOf(AccessRefusedException.class);
    }

    @Test
    void anExpiredKeyIsRefused() {
        ApiKey expired = key(null);
        expired.setExpiresAt(Instant.now().minusSeconds(1));

        assertThatThrownBy(() -> AccessMapper.forApiKey(expired, user(null, UserRole.ADMIN), roles))
                .isInstanceOf(AccessRefusedException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void aKeyThatExpiresLaterIsAccepted() {
        ApiKey later = key(null);
        later.setExpiresAt(Instant.now().plusSeconds(3600));

        assertThat(AccessMapper.forApiKey(later, user(null, UserRole.ADMIN), roles).type())
                .isEqualTo(PrincipalType.API_KEY);
    }

    private static User user(AccessAssignment access, UserRole... legacy) {
        return User.builder().id("u-1").tenantId(TENANT).status(UserStatus.ACTIVE)
                .roles(new java.util.ArrayList<>(List.of(legacy))).access(access).build();
    }

    private static ApiKey key(AccessAssignment access) {
        ApiKey key = ApiKey.builder().keyId("k-1").tenantId(TENANT).userId("u-1").access(access).build();
        key.setEnabled(true);
        return key;
    }

    private static AccessAssignment assignment(String roleId, ScopeAssignment scope) {
        return AccessAssignment.builder().roleId(roleId).scope(scope).build();
    }

    private static ScopeAssignment organizations(String... ids) {
        return ScopeAssignment.builder().type(ScopeType.ORGANIZATIONS).organizationIds(List.of(ids)).build();
    }

    private static Role role(Map<String, String> levels) {
        return Role.builder().tenantId(TENANT).levels(new HashMap<>(levels)).build();
    }

    @Test
    void monitoring_onlyWithEveryCustomer() {
        AccessLevels technician = BuiltInRole.TECHNICIAN.getTemplateLevels();

        assertThat(AccessMapper.withinScope(technician, CustomerScope.of(java.util.Set.of("org-a")))
                .level(Area.MONITORING)).isEqualTo(Level.NONE);
        assertThat(AccessMapper.withinScope(technician, CustomerScope.allCustomers())).isEqualTo(technician);
    }
}
