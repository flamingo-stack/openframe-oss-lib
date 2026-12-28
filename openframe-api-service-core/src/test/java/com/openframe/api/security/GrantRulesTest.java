package com.openframe.api.security;

import com.openframe.api.service.user.InvitationService;
import com.openframe.security.access.AccessRoleHierarchy;
import com.openframe.security.access.AccessCheck;
import static org.assertj.core.api.Assertions.catchThrowable;
import com.openframe.api.exception.UserNotFoundException;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.dto.ApiKeyCustomers;
import com.openframe.api.dto.Role;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import com.openframe.graphql.relay.NodeType;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.User;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.AccessPreset;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.api.service.access.MemberAssignment;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.dto.access.SetUserAccessInput;
import com.openframe.api.dto.access.AccessAssignmentInput;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.exception.GrantNotAllowedException;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.graphql.relay.RelayIdCodec;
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

    private static final RelayIdCodec CODEC = new RelayIdCodec();

    private static final AccessLevels TICKETS_MANAGE = AccessLevels.of(Map.of(
            Area.TICKETS, Level.MANAGE, Area.USERS_AND_ROLES, Level.MANAGE));
    private static final RoleView HELPDESK = custom("helpdesk", AccessLevels.of(Map.of(Area.TICKETS, Level.MANAGE)));
    private static final RoleView DEVICES = custom("devices", AccessLevels.of(Map.of(Area.DEVICES, Level.MANAGE)));

    private final RoleService roleService = mock(RoleService.class);
    private final RolesFeature rolesFeature = mock(RolesFeature.class);
    private final AccessSettingsService accessSettingsService = mock(AccessSettingsService.class);
    private final UserAccessService userAccessService = mock(UserAccessService.class);
    private final InvitationService invitationService = mock(InvitationService.class);
    private final GrantRules rules = new GrantRules(roleService, rolesFeature, accessSettingsService, userAccessService,
            new GraphQLAccessMapper(CODEC), new AccessCheck(AccessRoleHierarchy.create()), invitationService);

    @BeforeEach
    void rolesOn() {
        when(rolesFeature.isEnabled()).thenReturn(true);
        when(roleService.requireRole("ADMIN")).thenReturn(builtIn(BuiltInRole.ADMIN));
        when(roleService.requireRole("TECHNICIAN")).thenReturn(builtIn(BuiltInRole.TECHNICIAN));
        when(roleService.requireRole("READ_ONLY")).thenReturn(builtIn(BuiltInRole.READ_ONLY));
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
        assertThat(rules.canEditRole("whatever", AccessLevels.highest(), enforce("u1", BuiltInRole.ADMIN))).isTrue();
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
    void editRole_ownRole_refusedEvenWithinTheCallersLevels() {
        when(roleService.requireRole("manager")).thenReturn(custom("manager", TICKETS_MANAGE));

        assertRefused(() -> rules.canEditRole("manager", AccessLevels.none(), manager()), GrantRefusal.OWN_ROLE);
        assertRefused(() -> rules.canEditRole("manager", null, manager()), GrantRefusal.OWN_ROLE);
    }

    @Test
    void deleteRole_ownRole_refused() {
        when(roleService.requireRole("manager")).thenReturn(custom("manager", TICKETS_MANAGE));

        assertRefused(() -> rules.canDeleteRole("manager", manager()), GrantRefusal.OWN_ROLE);
    }

    @Test
    void editRole_ownCustomRoleHoldingEverything_refusedBeforeTheHoldsEverythingShortcut() {
        Authentication everything = enforce("u1", "full", AccessLevels.highest(), CustomerScope.allCustomers());

        assertRefused(() -> rules.canEditRole("full", AccessLevels.none(), everything), GrantRefusal.OWN_ROLE);
        assertRefused(() -> rules.canDeleteRole("full", everything), GrantRefusal.OWN_ROLE);
        assertThat(rules.canEditRole("helpdesk", AccessLevels.none(), everything)).isTrue();
    }

    @Test
    void editRole_ownTechnicianRole_refused() {
        Authentication technicianManager = enforce("u1", "TECHNICIAN",
                BuiltInRole.TECHNICIAN.getTemplateLevels().with(Area.USERS_AND_ROLES, Level.MANAGE),
                CustomerScope.allCustomers());

        assertRefused(() -> rules.canEditRole("TECHNICIAN", null, technicianManager), GrantRefusal.OWN_ROLE);
    }

    @Test
    void editRole_ownLockedRole_leftToTheServiceAsBefore() {
        assertThat(rules.canEditRole("ADMIN", null, enforce("u1", BuiltInRole.ADMIN))).isTrue();
        assertThat(rules.canEditRole("OWNER", null, enforce("u1", BuiltInRole.OWNER))).isTrue();
        assertThat(rules.canDeleteRole("ADMIN", modeOff("u1", "ADMIN"))).isTrue();
    }

    @Test
    void ownerAndAdmin_editAndDeleteOtherRoles_asBefore() {
        for (Authentication caller : List.of(enforce("u1", BuiltInRole.OWNER), enforce("u1", BuiltInRole.ADMIN),
                modeOff("u1", "OWNER"))) {
            assertThat(rules.canEditRole("TECHNICIAN", AccessLevels.none(), caller)).isTrue();
            assertThat(rules.canEditRole("READ_ONLY", BuiltInRole.READ_ONLY.getTemplateLevels(), caller)).isTrue();
            assertThat(rules.canEditRole("helpdesk", AccessLevels.highest(), caller)).isTrue();
            assertThat(rules.canDeleteRole("helpdesk", caller)).isTrue();
        }
    }

    @Test
    void editRole_anotherRoleWithinCaller_stillAllowed() {
        when(roleService.requireRole("helpdesk")).thenReturn(HELPDESK);

        assertThat(rules.canEditRole("helpdesk", AccessLevels.of(Map.of(Area.TICKETS, Level.VIEW)), manager()))
                .isTrue();
    }

    @Test
    void apiKey_cannotEditItsOwnersRole_butMayEditAnother() {
        User owner = User.builder().id("u1").tenantId("tenant-1").status(UserStatus.ACTIVE)
                .access(AccessAssignment.builder().roleId("manager").build()).build();
        when(userAccessService.requirePerson("u1")).thenReturn(owner);
        when(roleService.requireRole("helpdesk")).thenReturn(HELPDESK);
        when(roleService.requireRole("key-role")).thenReturn(custom("key-role", TICKETS_MANAGE));
        Authentication key = enforce("u1", new Access.WithRole(PrincipalType.API_KEY, "key-role", TICKETS_MANAGE,
                CustomerScope.allCustomers()));

        assertRefused(() -> rules.canEditRole("manager", null, key), GrantRefusal.OWN_ROLE);
        assertRefused(() -> rules.canDeleteRole("manager", key), GrantRefusal.OWN_ROLE);
        assertThat(rules.canEditRole("helpdesk", null, key)).isTrue();
        assertThat(rules.canEditRole("key-role", null, key)).isTrue();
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

    @Test
    void setAccess_adminGivesTechnicianToAnotherAdmin_allowed() {
        target("u2", UserStatus.ACTIVE, UserRole.ADMIN);

        assertThat(rules.canSetAccess(setAccess("u2", "TECHNICIAN"), enforce("u1", BuiltInRole.ADMIN))).isTrue();
    }

    @Test
    void setAccess_modeOffAdminToken_sameAnswerAsAnAdmin() {
        target("u2", UserStatus.ACTIVE, UserRole.ADMIN);

        assertThat(rules.canSetAccess(setAccess("u2", "TECHNICIAN"), modeOff("u1", "ADMIN"))).isTrue();
    }

    @Test
    void setAccess_yourself_refused() {
        target("u1", UserStatus.ACTIVE, UserRole.ADMIN);

        assertRefused(() -> rules.canSetAccess(setAccess("u1", "TECHNICIAN"), enforce("u1", BuiltInRole.OWNER)),
                GrantRefusal.SELF);
    }

    @Test
    void setAccess_theOwner_refused() {
        target("u2", UserStatus.ACTIVE, UserRole.OWNER);

        assertRefused(() -> rules.canSetAccess(setAccess("u2", "ADMIN"), enforce("u1", BuiltInRole.ADMIN)),
                GrantRefusal.OWNER);
    }

    @Test
    void setAccess_givingTheOwnerRole_refused() {
        target("u2", UserStatus.ACTIVE, UserRole.ADMIN);

        assertRefused(() -> rules.canSetAccess(setAccess("u2", "OWNER"), enforce("u1", BuiltInRole.OWNER)),
                GrantRefusal.OWNER);
    }

    @Test
    void setAccess_personNoLongerActive_refused() {
        target("u2", UserStatus.DELETED, UserRole.ADMIN);

        assertRefused(() -> rules.canSetAccess(setAccess("u2", "TECHNICIAN"), enforce("u1", BuiltInRole.ADMIN)),
                GrantRefusal.NOT_ACTIVE);
    }

    @Test
    void setAccess_managerChangingAnAdmin_refusedAsAboveThem() {
        target("u2", UserStatus.ACTIVE, UserRole.ADMIN);
        when(roleService.levelsOf("ADMIN")).thenReturn(BuiltInRole.ADMIN.getTemplateLevels());

        assertRefused(() -> rules.canSetAccess(setAccess("u2", "helpdesk"), manager()), GrantRefusal.ABOVE_YOUR_ACCESS);
    }

    @Test
    void setAccess_managerGivingARoleWithinTheirs_allowed() {
        User helpdeskPerson = target("u2", UserStatus.ACTIVE);
        helpdeskPerson.setAccess(AccessAssignment.builder().roleId("helpdesk").build());
        when(roleService.levelsOf("helpdesk")).thenReturn(HELPDESK.levels());
        when(roleService.requireRole("helpdesk")).thenReturn(HELPDESK);

        assertThat(rules.canSetAccess(setAccess("u2", "helpdesk"), manager())).isTrue();
    }

    @Test
    void setAccess_managerGivingARoleAboveTheirs_refused() {
        User helpdeskPerson = target("u2", UserStatus.ACTIVE);
        helpdeskPerson.setAccess(AccessAssignment.builder().roleId("helpdesk").build());
        when(roleService.levelsOf("helpdesk")).thenReturn(HELPDESK.levels());
        when(roleService.requireRole("devices")).thenReturn(DEVICES);

        assertRefused(() -> rules.canSetAccess(setAccess("u2", "devices"), manager()), GrantRefusal.ROLE_ABOVE_YOURS);
    }

    @Test
    void setAccess_scopedManagerGivingEveryCustomer_refused() {
        User helpdeskPerson = target("u2", UserStatus.ACTIVE);
        helpdeskPerson.setAccess(AccessAssignment.builder().roleId("helpdesk").scope(ScopeAssignment.builder()
                .type(ScopeType.ORGANIZATIONS).organizationIds(List.of("org-1")).build()).build());
        when(roleService.levelsOf("helpdesk")).thenReturn(HELPDESK.levels());
        when(roleService.requireRole("helpdesk")).thenReturn(HELPDESK);
        Authentication scopedManager = enforce("u1", "manager", TICKETS_MANAGE, customers("org-1"));

        assertRefused(() -> rules.canSetAccess(setAccess("u2", "helpdesk"), scopedManager),
                GrantRefusal.CUSTOMERS_OUTSIDE_YOURS);
    }

    @Test
    void setAccess_roleBelowAdminWhileRolesOff_refused() {
        when(rolesFeature.isEnabled()).thenReturn(false);
        target("u2", UserStatus.ACTIVE, UserRole.ADMIN);

        assertRefused(() -> rules.canSetAccess(setAccess("u2", "TECHNICIAN"), modeOff("u1", "ADMIN")),
                GrantRefusal.ROLES_NOT_ENABLED);
    }

    @Test
    void invite_rolesOffNoRoleSent_legacyAdminMayInviteAsToday() {
        when(rolesFeature.isEnabled()).thenReturn(false);
        when(accessSettingsService.appliesDefault()).thenReturn(false);

        assertThat(rules.canInvite(null, modeOff("u1", "ADMIN"))).isTrue();
        assertThat(rules.canInvite(null, modeOff("u1", "OWNER"))).isTrue();
    }

    @Test
    void invite_tokenWithoutARole_refused() {
        assertThat(rules.canInvite(null, modeOff("u1"))).isFalse();
    }

    @Test
    void invite_technicianWithViewOnPeople_refused() {
        assertThat(rules.canInvite(null, enforce("u1", BuiltInRole.TECHNICIAN))).isFalse();
    }

    @Test
    void invite_managerWithTheDefaultAboveThem_refused() {
        when(accessSettingsService.appliesDefault()).thenReturn(true);
        when(accessSettingsService.defaultAssignment())
                .thenReturn(MemberAssignment.of("TECHNICIAN", CustomerScope.allCustomers()));

        assertRefused(() -> rules.canInvite(null, manager()), GrantRefusal.ROLE_ABOVE_YOURS);
    }

    @Test
    void invite_managerWithARoleWithinTheirs_allowed() {
        when(roleService.requireRole("helpdesk")).thenReturn(HELPDESK);

        assertThat(rules.canInvite(AccessAssignmentInput.builder().roleId("helpdesk").build(), manager())).isTrue();
    }

    @Test
    void inviteOverRest_managerNamingAdmin_refused() {
        assertRefused(() -> rules.canInviteOverRest(List.of(Role.ADMIN), manager()), GrantRefusal.ROLE_ABOVE_YOURS);
    }

    @Test
    void inviteOverRest_adminAndTodaysLegacyAdmin_mayNameAdmin() {
        when(rolesFeature.isEnabled()).thenReturn(false);

        assertThat(rules.canInviteOverRest(List.of(Role.ADMIN), enforce("u1", BuiltInRole.ADMIN))).isTrue();
        assertThat(rules.canInviteOverRest(List.of(Role.ADMIN), modeOff("u1", "ADMIN"))).isTrue();
    }

    @Test
    void inviteOverRest_noRoles_followsTheTenantDefault() {
        when(accessSettingsService.appliesDefault()).thenReturn(true);
        when(accessSettingsService.defaultAssignment())
                .thenReturn(MemberAssignment.of("TECHNICIAN", CustomerScope.allCustomers()));

        assertRefused(() -> rules.canInviteOverRest(null, manager()), GrantRefusal.ROLE_ABOVE_YOURS);
        assertRefused(() -> rules.canInviteOverRest(List.of(), manager()), GrantRefusal.ROLE_ABOVE_YOURS);
        assertThat(rules.canInviteOverRest(null, enforce("u1", BuiltInRole.ADMIN))).isTrue();
    }

    @Test
    void inviteOverRest_withoutPeopleManage_refused() {
        assertThat(rules.canInviteOverRest(List.of(Role.ADMIN), enforce("u1", BuiltInRole.TECHNICIAN))).isFalse();
        assertThat(rules.canInviteOverRest(List.of(Role.ADMIN), modeOff("u1"))).isFalse();
    }

    @Test
    void resend_managerOfAStoredAdminInvitation_refused_asNamingAdminIs() {
        when(invitationService.storedAccessOf("inv-1"))
                .thenReturn(Optional.of(MemberAssignment.of(BuiltInRole.ADMIN.getId(), CustomerScope.allCustomers())));

        assertRefused(() -> rules.canResendInvitation("inv-1", manager()), GrantRefusal.ROLE_ABOVE_YOURS);
        assertRefused(() -> rules.canResendInvitation(CODEC.encode(NodeType.INVITATION, "inv-1"), manager()),
                GrantRefusal.ROLE_ABOVE_YOURS);
    }

    @Test
    void resend_legacyAdminInvitation_adminAndTodaysLegacyAdminMayResend() {
        when(rolesFeature.isEnabled()).thenReturn(false);
        when(invitationService.storedAccessOf("inv-1"))
                .thenReturn(Optional.of(MemberAssignment.of(null, List.of("ADMIN"))));

        assertThat(rules.canResendInvitation("inv-1", enforce("u1", BuiltInRole.ADMIN))).isTrue();
        assertThat(rules.canResendInvitation("inv-1", modeOff("u1", "ADMIN"))).isTrue();
    }

    @Test
    void resend_invitationWithinTheManagersLevels_allowed_unknownLeftToTheOperation() {
        when(invitationService.storedAccessOf("inv-ro"))
                .thenReturn(Optional.of(MemberAssignment.of("READ_ONLY", CustomerScope.allCustomers())));

        assertThat(rules.canResendInvitation("inv-ro", enforce("u1", BuiltInRole.ADMIN))).isTrue();
        assertThat(rules.canResendInvitation("missing", enforce("u1", BuiltInRole.ADMIN))).isTrue();
        assertThat(rules.canResendInvitation("inv-ro", enforce("u1", BuiltInRole.TECHNICIAN))).isFalse();
    }

    @Test
    void setDefault_adminAnyPreset_managerNothingAboveThem() {
        assertThat(rules.canSetDefault(AccessPreset.ADMIN_ALL_CUSTOMERS, enforce("u1", BuiltInRole.ADMIN))).isTrue();
        assertRefused(() -> rules.canSetDefault(AccessPreset.READ_ONLY_ALL_CUSTOMERS, manager()),
                GrantRefusal.ROLE_ABOVE_YOURS);
    }

    @Test
    void apiKey_withoutARole_followsItsOwner_soAlwaysAllowed() {
        assertThat(rules.canGrantKey(null, null, modeOff("u1", "ADMIN"))).isTrue();
    }

    @Test
    void apiKey_ownerRole_refused() {
        assertRefused(() -> rules.canGrantKey("OWNER", null, enforce("u1", BuiltInRole.OWNER)), GrantRefusal.OWNER);
    }

    @Test
    void apiKey_roleWithinTheCaller_allowed_aboveRefused_customersFromTheirsOnly() {
        when(roleService.requireRole("helpdesk")).thenReturn(HELPDESK);
        Authentication scoped = enforce("u1", "manager", TICKETS_MANAGE.with(Area.API_KEYS, Level.VIEW),
                customers("org-1"));

        assertThat(rules.canGrantKey("helpdesk", new ApiKeyCustomers(false, List.of("org-1")), scoped)).isTrue();
        assertRefused(() -> rules.canGrantKey("helpdesk", ApiKeyCustomers.allCustomers(), scoped),
                GrantRefusal.CUSTOMERS_OUTSIDE_YOURS);
        assertRefused(() -> rules.canGrantKey("ADMIN", null, scoped), GrantRefusal.ROLE_ABOVE_YOURS);
    }

    @Test
    void apiKey_withoutApiKeysView_refusedBeforeTheGrantRules() {
        assertThat(rules.canGrantKey(null, null, enforce("u1", BuiltInRole.READ_ONLY))).isFalse();
        assertThat(rules.canGrantKey(null, null, modeOff("u1"))).isFalse();
    }

    @Test
    void apiKey_roleBelowAdminWhileRolesOff_refused() {
        when(rolesFeature.isEnabled()).thenReturn(false);

        assertRefused(() -> rules.canGrantKey("TECHNICIAN", null, modeOff("u1", "ADMIN")),
                GrantRefusal.ROLES_NOT_ENABLED);
    }

    @Test
    void removeUser_ownAccount_alwaysAllowed() {
        assertThat(rules.canRemoveUserById("u1", enforce("u1", BuiltInRole.READ_ONLY))).isTrue();
    }

    @Test
    void removeUser_ownerOrInactive_leftToTheServiceAsToday() {
        target("owner", UserStatus.ACTIVE, UserRole.OWNER);
        target("gone", UserStatus.DELETED, UserRole.ADMIN);

        assertThat(rules.canRemoveUserById("owner", modeOff("u1", "ADMIN"))).isTrue();
        assertThat(rules.canRemoveUserById("gone", modeOff("u1", "ADMIN"))).isTrue();
    }

    @Test
    void removeUser_readOnly_refused() {
        target("u2", UserStatus.ACTIVE, UserRole.ADMIN);

        assertThat(rules.canRemoveUserById("u2", enforce("u1", BuiltInRole.READ_ONLY))).isFalse();
    }

    @Test
    void setAccess_personOfAnotherTenant_notFound() {
        when(userAccessService.requirePerson("other-tenant")).thenThrow(new UserNotFoundException("other-tenant"));

        assertThat(catchThrowable(() -> rules.canSetAccess(setAccess("other-tenant", "TECHNICIAN"),
                enforce("u1", BuiltInRole.ADMIN)))).isInstanceOf(UserNotFoundException.class);
    }

    @Test
    void removeUser_personOfAnotherTenant_notFound() {
        when(userAccessService.requirePerson("other-tenant")).thenThrow(new UserNotFoundException("other-tenant"));

        assertThat(catchThrowable(() -> rules.canRemoveUserById("other-tenant", modeOff("u1", "ADMIN"))))
                .isInstanceOf(UserNotFoundException.class);
    }

    @Test
    void removeRow_matchesWhatDeleteUserAllows() {
        Authentication admin = enforce("u1", BuiltInRole.ADMIN);

        assertThat(rules.decideRemove(row("u1", "ACTIVE", "ADMIN"), admin).isAllowed()).isTrue();
        assertThat(rules.decideRemove(row("u1", "ACTIVE", "OWNER", "ADMIN"), enforce("u1", BuiltInRole.OWNER))
                .refusal()).isEqualTo(GrantRefusal.OWNER);
        assertThat(rules.decideRemove(row("u1", "ACTIVE"), enforce("u1", BuiltInRole.READ_ONLY)).isAllowed())
                .isTrue();
        assertThat(rules.decideRemove(row("u2", "ACTIVE", "OWNER", "ADMIN"), admin).refusal())
                .isEqualTo(GrantRefusal.OWNER);
        assertThat(rules.decideRemove(row("u4", "ACTIVE", "ADMIN"), admin).isAllowed()).isTrue();
    }

    @Test
    void employeeRows_reasonPerRow() {
        Authentication admin = enforce("u1", BuiltInRole.ADMIN);

        assertThat(rules.decideEdit(row("u1", "ACTIVE", "ADMIN"), admin).refusal()).isEqualTo(GrantRefusal.SELF);
        assertThat(rules.decideEdit(row("u2", "ACTIVE", "OWNER", "ADMIN"), admin).refusal())
                .isEqualTo(GrantRefusal.OWNER);
        assertThat(rules.decideEdit(row("u3", "DELETED", "ADMIN"), admin).refusal())
                .isEqualTo(GrantRefusal.NOT_ACTIVE);
        assertThat(rules.decideEdit(row("u4", "ACTIVE", "ADMIN"), admin).isAllowed()).isTrue();
        assertThat(rules.decideEdit(row("u4", "ACTIVE", "ADMIN"), enforce("u1", BuiltInRole.TECHNICIAN)).refusal())
                .isEqualTo(GrantRefusal.NO_PERMISSION);
    }

    private User target(String id, UserStatus status, UserRole... roles) {
        User user = User.builder().id(id).tenantId("tenant-1").status(status).roles(List.of(roles)).build();
        when(userAccessService.requirePerson(id)).thenReturn(user);
        return user;
    }

    private static SetUserAccessInput setAccess(String userId, String roleId) {
        return SetUserAccessInput.builder().userId(CODEC.encode(NodeType.USER, userId)).roleId(roleId).build();
    }

    private static UserResponse row(String id, String status, String... roles) {
        return UserResponse.builder().id(id).status(status).roles(List.of(roles)).build();
    }

    private static void assertRefused(ThrowingCallable call, GrantRefusal reason) {
        GrantNotAllowedException refused = catchThrowableOfType(GrantNotAllowedException.class, call);
        assertThat(refused).as("expected %s", reason).isNotNull();
        assertThat(refused.getRefusal()).isEqualTo(reason);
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
