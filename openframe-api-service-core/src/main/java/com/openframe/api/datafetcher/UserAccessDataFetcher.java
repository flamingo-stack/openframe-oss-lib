package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dataloader.OrganizationDataLoader;
import com.openframe.api.dataloader.RoleDataLoader;
import com.openframe.api.dto.access.CustomersView;
import com.openframe.api.dto.access.DefaultAccessView;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.dto.access.SetDefaultAccessInput;
import com.openframe.api.dto.access.SetUserAccessInput;
import com.openframe.api.dto.access.SetUserAccessPayload;
import com.openframe.api.dto.invitation.InvitationResponse;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.security.CallerAccess;
import com.openframe.api.security.GrantDecision;
import com.openframe.api.security.GrantRefusal;
import com.openframe.api.security.GrantRules;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.MemberAssignment;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.service.user.UserService;
import com.openframe.data.document.access.AccessPreset;
import com.openframe.data.document.organization.Organization;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * A person's role and customers, invitations' access and the default for new people (design doc #55,
 * section 3). Employee rows carry {@code canEdit}, {@code canRemove} and {@code reason} from the grant rules, so
 * the frontend never repeats them.
 */
@DgsComponent
@RequiredArgsConstructor
@Validated
public class UserAccessDataFetcher {

    private final UserAccessService userAccessService;
    private final UserService userService;
    private final AccessSettingsService accessSettingsService;
    private final RoleService roleService;
    private final RolesFeature rolesFeature;
    private final GrantRules grantRules;
    private final GraphQLAccessMapper mapper;
    private final AccessCheck accessCheck;

    @DgsMutation
    @PreAuthorize("@grantRules.canSetAccess(#input, authentication)")
    public SetUserAccessPayload setUserAccess(@InputArgument @Valid SetUserAccessInput input) {
        String userId = mapper.toUserId(input.getUserId());
        userAccessService.setAccess(userId, input.getRoleId(), mapper.toScope(input.getCustomers()));
        return new SetUserAccessPayload(userService.getUserById(userId));
    }

    @DgsQuery
    @RequiresPermission(Permissions.USERS_AND_ROLES_VIEW)
    public DefaultAccessView defaultAccess() {
        return new DefaultAccessView(accessSettingsService.defaultPreset(), rolesFeature.isEnabled());
    }

    @DgsMutation
    @PreAuthorize("@grantRules.canSetDefault(#input.preset, authentication)")
    public DefaultAccessView setDefaultAccess(@InputArgument @Valid SetDefaultAccessInput input) {
        String actorId = CallerAccess.requireUserId(SecurityContextHolder.getContext().getAuthentication());
        AccessPreset preset = accessSettingsService.setDefaultPreset(input.getPreset(), actorId);
        return new DefaultAccessView(preset, rolesFeature.isEnabled());
    }

    @DgsData(parentType = "DefaultAccess", field = "role")
    public RoleView defaultAccessRole(DgsDataFetchingEnvironment environment) {
        DefaultAccessView view = environment.getSource();
        return roleService.describeRoles(List.of(view.preset().getRoleId())).get(view.preset().getRoleId());
    }

    @DgsData(parentType = "DefaultAccess", field = "customers")
    public CustomersView defaultAccessCustomers(DgsDataFetchingEnvironment environment) {
        DefaultAccessView view = environment.getSource();
        return mapper.toCustomers(AccessSettingsService.scopeOf(view.preset()), List.of());
    }

    @DgsData(parentType = "User", field = "createdAt")
    public Instant userCreatedAt(DgsDataFetchingEnvironment environment) {
        UserResponse user = environment.getSource();
        return user.getCreatedAt() == null ? null : user.getCreatedAt().toInstant(ZoneOffset.UTC);
    }

    /** The person's role: for Users and roles View or the person themselves; null otherwise (see {@link #seesAccessOf}). */
    @DgsData(parentType = "User", field = "role")
    public CompletableFuture<RoleView> userRole(DgsDataFetchingEnvironment environment) {
        UserResponse user = environment.getSource();
        if (!seesAccessOf(user)) {
            return CompletableFuture.completedFuture(null);
        }
        return roleOf(MemberAssignment.of(user.getAccess(), user.getRoles()), environment);
    }

    /** The person's customers: for Users and roles View or the person themselves; none otherwise. */
    @DgsData(parentType = "User", field = "customers")
    public CompletableFuture<CustomersView> userCustomers(DgsDataFetchingEnvironment environment) {
        UserResponse user = environment.getSource();
        if (!seesAccessOf(user)) {
            return CompletableFuture.completedFuture(new CustomersView(false, List.of()));
        }
        return customersOf(MemberAssignment.of(user.getAccess(), user.getRoles()).scope(), environment);
    }

    @DgsData(parentType = "User", field = "canEdit")
    public boolean userCanEdit(DgsDataFetchingEnvironment environment) {
        return decisionOn(environment).isAllowed();
    }

    @DgsData(parentType = "User", field = "canRemove")
    public boolean userCanRemove(DgsDataFetchingEnvironment environment) {
        UserResponse user = environment.getSource();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return grantRules.decideRemove(user, authentication).isAllowed();
    }

    @DgsData(parentType = "User", field = "reason")
    public GrantRefusal userAccessReason(DgsDataFetchingEnvironment environment) {
        return decisionOn(environment).refusal();
    }

    @DgsData(parentType = "Invitation", field = "role")
    public CompletableFuture<RoleView> invitationRole(DgsDataFetchingEnvironment environment) {
        InvitationResponse invitation = environment.getSource();
        return roleOf(invitationAssignment(invitation), environment);
    }

    @DgsData(parentType = "Invitation", field = "customers")
    public CompletableFuture<CustomersView> invitationCustomers(DgsDataFetchingEnvironment environment) {
        InvitationResponse invitation = environment.getSource();
        return customersOf(invitationAssignment(invitation).scope(), environment);
    }

    private static MemberAssignment invitationAssignment(InvitationResponse invitation) {
        List<String> roles = invitation.getRoles() == null
                ? List.of()
                : invitation.getRoles().stream().map(Enum::name).toList();
        return MemberAssignment.of(invitation.getAccess(), roles);
    }

    private static CompletableFuture<RoleView> roleOf(MemberAssignment assignment,
                                                      DgsDataFetchingEnvironment environment) {
        DataLoader<String, RoleView> roles = environment.getDataLoader(RoleDataLoader.NAME);
        return roles.load(assignment.roleId());
    }

    /**
     * The scope's customers by name, read through the page's {@link OrganizationDataLoader}: one read of the
     * organizations for every customer-scoped row on the page, not one per row.
     */
    private CompletableFuture<CustomersView> customersOf(CustomerScope scope, DgsDataFetchingEnvironment environment) {
        if (scope.all() || scope.organizationIds().isEmpty()) {
            return CompletableFuture.completedFuture(mapper.toCustomers(scope, List.of()));
        }
        DataLoader<String, Organization> organizations = environment.getDataLoader(OrganizationDataLoader.NAME);
        return organizations.loadMany(List.copyOf(scope.organizationIds()))
                .thenApply(found -> mapper.toCustomers(scope, found.stream()
                        .filter(Objects::nonNull)
                        .sorted(Comparator.comparing(Organization::getName, String.CASE_INSENSITIVE_ORDER))
                        .toList()));
    }

    /**
     * Whether the caller may see this person's role and customers. A User is reached from other areas too (a
     * script's author, a time entry, an article's author), so the person's access is shown only with Users and roles
     * View, or to the person themselves.
     */
    private boolean seesAccessOf(UserResponse user) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return accessCheck.has(authentication, Permissions.USERS_AND_ROLES_VIEW)
                || CallerAccess.isCaller(authentication, user.getId());
    }

    /** The grant rules on this row, for the current caller. */
    private GrantDecision decisionOn(DgsDataFetchingEnvironment environment) {
        UserResponse user = environment.getSource();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return grantRules.decideEdit(user, authentication);
    }
}
