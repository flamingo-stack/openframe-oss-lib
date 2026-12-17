package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.access.AccessCatalogueView;
import com.openframe.api.dto.access.AreaLevel;
import com.openframe.api.dto.access.CreateRoleCommand;
import com.openframe.api.dto.access.CreateRoleInput;
import com.openframe.api.dto.access.CustomersView;
import com.openframe.api.dto.access.DeleteRoleInput;
import com.openframe.api.dto.access.DeleteRolePayload;
import com.openframe.api.dto.access.RoleHolders;
import com.openframe.api.dto.access.RolePayload;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.dto.access.UpdateRoleCommand;
import com.openframe.api.dto.access.UpdateRoleInput;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.security.GrantRules;
import com.openframe.api.service.access.AccessCatalogue;
import com.openframe.api.service.access.CustomerScopeService;
import com.openframe.api.service.access.RoleService;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * Roles and the permission catalogue (design doc #55). Every operation names its permission; role changes also
 * pass the {@code grantRules} bean.
 */
@DgsComponent
@RequiredArgsConstructor
@Validated
public class AccessDataFetcher {

    private final RoleService roleService;
    private final GrantRules grantRules;
    private final CustomerScopeService customerScopeService;
    private final GraphQLAccessMapper mapper;

    @DgsQuery
    @RequiresPermission(Permissions.USERS_AND_ROLES_VIEW)
    public AccessCatalogueView accessCatalogue() {
        return AccessCatalogue.view();
    }

    @DgsQuery
    @RequiresPermission(Permissions.USERS_AND_ROLES_VIEW)
    public List<RoleView> roles() {
        return roleService.listRoles();
    }

    @DgsQuery
    @RequiresPermission(Permissions.USERS_AND_ROLES_VIEW)
    public RoleView role(@InputArgument @NotBlank String id) {
        return roleService.findRole(id).orElse(null);
    }

    @DgsQuery
    @PreAuthorize("hasAnyAuthority('USERS_AND_ROLES_MANAGE', 'API_KEYS_MANAGE')")
    public List<RoleView> grantableRoles() {
        return grantRules.grantableRoles(SecurityContextHolder.getContext().getAuthentication());
    }

    @DgsQuery
    @PreAuthorize("hasAnyAuthority('USERS_AND_ROLES_MANAGE', 'API_KEYS_MANAGE')")
    public CustomersView grantableCustomers() {
        CustomerScope scope = grantRules.grantableCustomers(SecurityContextHolder.getContext().getAuthentication());
        return mapper.toCustomers(scope, customerScopeService.customersOf(scope));
    }

    @DgsMutation
    @PreAuthorize("hasAuthority('USERS_AND_ROLES_MANAGE') and @grantRules.canDefineRole(#input.toLevels(), authentication)")
    public RolePayload createRole(@InputArgument @Valid CreateRoleInput input) {
        return new RolePayload(roleService.createRole(CreateRoleCommand.builder()
                .name(input.getName())
                .description(input.getDescription())
                .template(input.getTemplate())
                .levels(input.toLevels())
                .build()));
    }

    @DgsMutation
    @PreAuthorize("hasAuthority('USERS_AND_ROLES_MANAGE') "
            + "and @grantRules.canEditRole(#input.id, #input.toLevels(), authentication)")
    public RolePayload updateRole(@InputArgument @Valid UpdateRoleInput input) {
        return new RolePayload(roleService.updateRole(UpdateRoleCommand.builder()
                .id(input.getId())
                .version(input.getVersion())
                .name(input.getName())
                .description(input.getDescription())
                .levels(input.toLevels())
                .build()));
    }

    @DgsMutation
    @PreAuthorize("hasAuthority('USERS_AND_ROLES_MANAGE') and @grantRules.canDeleteRole(#input.id, authentication)")
    public DeleteRolePayload deleteRole(@InputArgument @Valid DeleteRoleInput input) {
        roleService.deleteRole(input.getId());
        return new DeleteRolePayload(input.getId());
    }

    /** Every area with its level, None included. */
    @DgsData(parentType = "Role", field = "levels")
    public List<AreaLevel> levels(DgsDataFetchingEnvironment environment) {
        RoleView role = environment.getSource();
        return AccessCatalogue.everyArea(role.levels());
    }

    /** Who holds the role; counted only when asked for. */
    @DgsData(parentType = "Role", field = "holders")
    public RoleHolders holders(DgsDataFetchingEnvironment environment) {
        RoleView role = environment.getSource();
        return roleService.holdersOf(role.id());
    }
}
