package com.openframe.api.service.access;

import com.openframe.api.dto.access.CustomersView;
import com.openframe.api.dto.access.AreaLevel;
import com.openframe.api.dto.me.MeAccessView;
import com.openframe.api.dto.me.MeFeaturesView;
import com.openframe.api.dto.me.MeRoleView;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.security.CallerAccess;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessRoleHierarchy;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What {@code /me} adds for the frontend's permission gates (design doc #55, section 5): the caller's type, role,
 * levels, customers, the catalogue permissions the backend checks (Manage already including View) and the roles
 * flag. Read from the request's authentication, so it answers the way the backend does: the resolved access with
 * {@code openframe.access.mode} on, today's Owner or Admin from the token with it off.
 */
@Service
@RequiredArgsConstructor
public class MeAccessService {

    /** Manage implies View, as method security applies it. */
    private static final RoleHierarchy HIERARCHY = AccessRoleHierarchy.create();

    /** Every catalogue permission, in catalogue order. */
    private static final List<String> CATALOGUE = catalogue();

    private final RoleService roleService;
    private final RolesFeature rolesFeature;
    private final CustomerScopeService customerScopeService;
    private final GraphQLAccessMapper accessMapper;

    /** The access fields of {@code /me}, from the request's authentication. */
    public MeAccessView describe(Authentication authentication, AuthPrincipal principal) {
        Optional<Access> access = CallerAccess.of(authentication);
        String type = access.map(Access::type).orElseGet(() -> typeOf(principal)).name();
        MeRoleView role = access.flatMap(MeAccessService::roleIdOf).flatMap(this::roleOf).orElse(null);
        List<AreaLevel> levels = access.map(MeAccessService::levelsOf).orElseGet(List::of);
        CustomerScope scope = access.map(Access::scope).orElseGet(() -> CustomerScope.of(Set.of()));
        CustomersView customers = accessMapper.toCustomers(scope, customerScopeService.customersOf(scope));
        List<String> permissions = access.map(MeAccessService::permissionsOf).orElseGet(List::of);
        return new MeAccessView(type, role, levels, customers, permissions,
                new MeFeaturesView(rolesFeature.isEnabled()));
    }

    /** A token without an access the backend can read: a device, or a person with no role. */
    private static PrincipalType typeOf(AuthPrincipal principal) {
        return principal.getActorType() == ActorType.AGENT ? PrincipalType.DEVICE : PrincipalType.STAFF;
    }

    private static Optional<String> roleIdOf(Access access) {
        return access instanceof Access.WithRole withRole ? Optional.of(withRole.roleId()) : Optional.empty();
    }

    /** The role shown; empty for a role that no longer exists (the person can do nothing). */
    private Optional<MeRoleView> roleOf(String roleId) {
        return Optional.ofNullable(roleService.describeRoles(List.of(roleId)).get(roleId))
                .map(role -> new MeRoleView(role.id(), role.name(), BuiltInRole.byId(role.id()).isPresent()));
    }

    /** Every area with its level, None included, in catalogue order. */
    private static List<AreaLevel> levelsOf(Access access) {
        return AccessCatalogue.everyArea(access.levels());
    }

    /** The catalogue permissions the access holds, Manage including View, in catalogue order. */
    private static List<String> permissionsOf(Access access) {
        List<GrantedAuthority> held = access.authorities().stream()
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();
        Set<String> reachable = HIERARCHY.getReachableGrantedAuthorities(held).stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        return CATALOGUE.stream().filter(reachable::contains).toList();
    }

    private static List<String> catalogue() {
        Set<String> permissions = new LinkedHashSet<>();
        for (Area area : Area.values()) {
            for (Level level : area.allowedLevels()) {
                if (level != Level.NONE) {
                    permissions.add(area.permission(level));
                }
            }
        }
        permissions.add(Permissions.OWNERSHIP_TRANSFER);
        return List.copyOf(permissions);
    }
}
