package com.openframe.api.security;

import com.openframe.security.access.AccessRoleHierarchy;
import com.openframe.security.access.AccessCheck;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.exception.GrantNotAllowedException;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import com.openframe.security.access.PrincipalType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.util.List;
import java.util.Map;

import static com.openframe.api.security.AccessAuthentications.customers;
import static com.openframe.api.security.AccessAuthentications.enforce;
import static com.openframe.api.security.AccessAuthentications.modeOff;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The grant rules on their own: levels at or below the caller's, customers from theirs, never Owner. */
class GrantRulesTest {

    private static final AccessLevels TICKETS_MANAGE = AccessLevels.of(Map.of(
            Area.TICKETS, Level.MANAGE, Area.USERS_AND_ROLES, Level.MANAGE));
    private static final RoleView HELPDESK = custom("helpdesk", AccessLevels.of(Map.of(Area.TICKETS, Level.MANAGE)));
    private static final RoleView DEVICES = custom("devices", AccessLevels.of(Map.of(Area.DEVICES, Level.MANAGE)));

    private final RoleService roleService = mock(RoleService.class);
    private final RolesFeature rolesFeature = mock(RolesFeature.class);
    private final GrantRules rules = new GrantRules(roleService, rolesFeature,
            new AccessCheck(AccessRoleHierarchy.create()));

    @BeforeEach
    void rolesOn() {
        when(rolesFeature.isEnabled()).thenReturn(true);
        when(roleService.listRoles()).thenReturn(List.of(builtIn(BuiltInRole.OWNER), builtIn(BuiltInRole.ADMIN),
                builtIn(BuiltInRole.TECHNICIAN), builtIn(BuiltInRole.READ_ONLY), HELPDESK, DEVICES));
    }

    @Test
    void defineRole_withinCaller_allowed() {
        assertThat(rules.canDefineRole(HELPDESK.levels(), manager())).isTrue();
    }

    @Test
    void defineRole_aboveCaller_refusedWithReason() {
        GrantNotAllowedException refused = catchThrowableOfType(GrantNotAllowedException.class,
                () -> rules.canDefineRole(DEVICES.levels(), manager()));

        assertThat(refused.getRefusal()).isEqualTo(GrantRefusal.ROLE_ABOVE_YOURS);
    }

    @Test
    void defineRole_modeOffAdminToken_allowedAsAdmin() {
        assertThat(rules.canDefineRole(BuiltInRole.ADMIN.getTemplateLevels(), modeOff("u1", "ADMIN"))).isTrue();
    }

    @Test
    void defineRole_withoutUsersAndRolesManage_refusedBeforeTheGrantRules() {
        assertThat(rules.canDefineRole(AccessLevels.none(), modeOff("machine-1", "AGENT"))).isFalse();
        assertThat(rules.canDefineRole(AccessLevels.none(), enforce("u1", BuiltInRole.TECHNICIAN))).isFalse();
    }

    @Test
    void pickers_peopleManagersAndKeyHolders() {
        assertThat(rules.canPickGrants(enforce("u1", BuiltInRole.TECHNICIAN))).isTrue();
        assertThat(rules.canPickGrants(enforce("u1", BuiltInRole.READ_ONLY))).isFalse();
        assertThat(rules.canPickGrants(modeOff("u1", "ADMIN"))).isTrue();
    }

    @Test
    void adminEditingAnyRole_noRoleLookupNeeded() {
        assertThat(rules.canEditRole("whatever", AccessLevels.allManage(), enforce("u1", BuiltInRole.ADMIN))).isTrue();
    }

    @Test
    void editRole_currentLevelsAboveCaller_refusedEvenWhenLowered() {
        when(roleService.requireRole("devices")).thenReturn(DEVICES);

        GrantNotAllowedException refused = catchThrowableOfType(GrantNotAllowedException.class,
                () -> rules.canEditRole("devices", AccessLevels.none(), manager()));

        assertThat(refused.getRefusal()).isEqualTo(GrantRefusal.ROLE_ABOVE_YOURS);
    }

    @Test
    void deleteRole_withinCaller_allowed() {
        when(roleService.requireRole("helpdesk")).thenReturn(HELPDESK);

        assertThat(rules.canDeleteRole("helpdesk", manager())).isTrue();
    }

    @Test
    void grantableRoles_admin_everythingButOwner() {
        assertThat(rules.grantableRoles(enforce("u1", BuiltInRole.ADMIN))).extracting(RoleView::id)
                .containsExactly("ADMIN", "TECHNICIAN", "READ_ONLY", "helpdesk", "devices");
    }

    @Test
    void grantableRoles_owner_neverOwner() {
        assertThat(rules.grantableRoles(enforce("u1", BuiltInRole.OWNER))).extracting(RoleView::id)
                .doesNotContain("OWNER");
    }

    @Test
    void grantableRoles_manager_onlyRolesWithinTheirLevels() {
        assertThat(rules.grantableRoles(manager())).extracting(RoleView::id).containsExactly("helpdesk");
    }

    @Test
    void grantableRoles_rolesOff_onlyAdmin() {
        when(rolesFeature.isEnabled()).thenReturn(false);

        assertThat(rules.grantableRoles(modeOff("u1", "ADMIN"))).extracting(RoleView::id).containsExactly("ADMIN");
    }

    @Test
    void grantableRoles_device_none() {
        assertThat(rules.grantableRoles(modeOff("machine-1", "AGENT"))).isEmpty();
    }

    @Test
    void grantableCustomers_scopedCaller_theirOwn() {
        Authentication scoped = enforce("u1", "helpdesk", TICKETS_MANAGE, customers("org-1", "org-2"));

        assertThat(rules.grantableCustomers(scoped)).isEqualTo(customers("org-1", "org-2"));
        assertThat(rules.grantableCustomers(enforce("u1", BuiltInRole.ADMIN))).isEqualTo(CustomerScope.allCustomers());
        assertThat(rules.grantableCustomers(modeOff("machine-1", "AGENT")).organizationIds()).isEmpty();
    }

    @Test
    void decideScope_onlyCustomersOfTheCaller() {
        Access.WithRole scoped = new Access.WithRole(PrincipalType.STAFF, "helpdesk", TICKETS_MANAGE,
                customers("org-1", "org-2"));

        assertThat(GrantRules.decideScope(customers("org-1"), scoped).isAllowed()).isTrue();
        assertThat(GrantRules.decideScope(customers("org-3"), scoped).refusal())
                .isEqualTo(GrantRefusal.CUSTOMERS_OUTSIDE_YOURS);
        assertThat(GrantRules.decideScope(CustomerScope.allCustomers(), scoped).refusal())
                .isEqualTo(GrantRefusal.CUSTOMERS_OUTSIDE_YOURS);
    }

    /** A person who manages tickets and people, every customer. */
    private static Authentication manager() {
        return enforce("u1", "manager", TICKETS_MANAGE, CustomerScope.allCustomers());
    }

    private static RoleView builtIn(BuiltInRole role) {
        return RoleView.builder().id(role.getId()).name(role.getId()).builtIn(true).locked(role.isLocked())
                .levels(role.getTemplateLevels()).build();
    }

    private static RoleView custom(String id, AccessLevels levels) {
        return RoleView.builder().id(id).name(id).levels(levels).build();
    }
}
