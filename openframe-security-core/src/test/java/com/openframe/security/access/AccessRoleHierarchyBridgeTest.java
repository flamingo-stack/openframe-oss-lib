package com.openframe.security.access;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The bridge from today's roles to the catalogue: with the mode off a token's {@code roles} claim reaches exactly
 * what it allowed before; in enforce the same roles come from the resolved access and add nothing to it.
 */
class AccessRoleHierarchyBridgeTest {

    private final RoleHierarchy hierarchy = AccessRoleHierarchy.create();

    @Test
    void admin_reachesEveryCataloguePermissionAndStaff_butNotOwnershipOrDevice() {
        Set<String> reachable = reachable(LegacyRoles.ADMIN);

        assertThat(reachable).containsAll(catalogueWithoutOwnership()).contains("STAFF", LegacyRoles.ADMIN)
                .doesNotContain(Permissions.OWNERSHIP_TRANSFER, "DEVICE", LegacyRoles.OWNER, "API_KEY", "MINGO");
    }

    @Test
    void owner_reachesAdminAndOwnershipTransfer() {
        Set<String> reachable = reachable(LegacyRoles.OWNER);

        assertThat(reachable).containsAll(catalogueWithoutOwnership())
                .contains(Permissions.OWNERSHIP_TRANSFER, LegacyRoles.ADMIN, "STAFF")
                .doesNotContain("DEVICE");
    }

    @Test
    void agent_reachesDeviceOnly() {
        assertThat(reachable(LegacyRoles.AGENT)).containsExactlyInAnyOrder(LegacyRoles.AGENT, "DEVICE");
    }

    @Test
    void aTokenWithoutRoles_reachesNothing() {
        assertThat(reachable()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(BuiltInRole.class)
    void enforce_theBridgeAddsNothingToAResolvedPerson(BuiltInRole role) {
        Access access = Access.staff(role);
        AccessJwtAuthentication authentication = new AccessJwtAuthentication(legacyToken(List.of()), access);

        Set<String> withBridge = names(hierarchy.getReachableGrantedAuthorities(authentication.getAuthorities()));
        Set<String> withoutBridge = withoutLegacyRoles(withBridge);

        assertThat(withoutBridge).isEqualTo(expectedFor(access));
    }

    @Test
    void enforce_aTechnicianGetsOnlyItsPermissions_whateverTheTokenClaims() {
        AccessJwtAuthentication technician = new AccessJwtAuthentication(
                legacyToken(List.of(LegacyRoles.ADMIN, LegacyRoles.OWNER)), Access.staff(BuiltInRole.TECHNICIAN));

        Set<String> reachable = names(hierarchy.getReachableGrantedAuthorities(technician.getAuthorities()));

        assertThat(reachable).contains(Permissions.DEVICES_MANAGE, Permissions.DEVICES_VIEW, Permissions.SETTINGS_VIEW,
                        "STAFF")
                .doesNotContain(LegacyRoles.ADMIN, LegacyRoles.OWNER, Permissions.SETTINGS_MANAGE,
                        Permissions.BILLING_VIEW, Permissions.AUDIT_LOG_VIEW, Permissions.OWNERSHIP_TRANSFER);
    }

    @Test
    void enforce_anAdminRoleKeyReachesItsPermissionsButNotStaff() {
        Access key = new Access.WithRole(PrincipalType.API_KEY, BuiltInRole.ADMIN.getId(),
                BuiltInRole.ADMIN.getTemplateLevels(), CustomerScope.allCustomers());
        AccessJwtAuthentication authentication = new AccessJwtAuthentication(legacyToken(List.of("ADMIN")), key);

        Set<String> reachable = names(hierarchy.getReachableGrantedAuthorities(authentication.getAuthorities()));

        assertThat(reachable).contains("API_KEY", Permissions.SETTINGS_MANAGE, Permissions.SETTINGS_VIEW)
                .doesNotContain("STAFF", LegacyRoles.ADMIN, LegacyRoles.OWNER, Permissions.OWNERSHIP_TRANSFER);
    }

    @Test
    void enforce_aDeviceReachesDeviceOnly() {
        Access device = Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of("org-a")));
        AccessJwtAuthentication authentication = new AccessJwtAuthentication(legacyToken(List.of()), device);

        assertThat(names(hierarchy.getReachableGrantedAuthorities(authentication.getAuthorities())))
                .containsExactlyInAnyOrder("DEVICE", LegacyRoles.AGENT);
    }

    /** What the access grants with Manage expanded to View: the bridge must not change it. */
    private Set<String> expectedFor(Access access) {
        Collection<GrantedAuthority> granted = access.authorities().stream()
                .map(SimpleGrantedAuthority::new)
                .collect(Collectors.toList());
        return names(viewHierarchy().getReachableGrantedAuthorities(granted));
    }

    /** The hierarchy without the bridge: Manage implies View, nothing else. */
    private static RoleHierarchy viewHierarchy() {
        RoleHierarchyImpl.Builder builder = RoleHierarchyImpl.withRolePrefix("");
        for (Area area : Area.values()) {
            if (area.canSet(Level.VIEW) && area.canSet(Level.MANAGE)) {
                builder.role(area.permission(Level.MANAGE)).implies(area.permission(Level.VIEW));
            }
        }
        return builder.build();
    }

    private Set<String> reachable(String... roles) {
        return names(hierarchy.getReachableGrantedAuthorities(AuthorityUtils.createAuthorityList(roles)));
    }

    private static Set<String> withoutLegacyRoles(Set<String> authorities) {
        Set<String> result = new LinkedHashSet<>(authorities);
        result.removeAll(Set.of(LegacyRoles.ADMIN, LegacyRoles.OWNER, LegacyRoles.AGENT));
        return result;
    }

    private static Set<String> catalogueWithoutOwnership() {
        Set<String> permissions = new LinkedHashSet<>();
        for (Area area : Area.values()) {
            for (Level level : area.allowedLevels()) {
                if (level != Level.NONE) {
                    permissions.add(area.permission(level));
                }
            }
        }
        return permissions;
    }

    private static JwtAuthenticationToken legacyToken(List<String> roles) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject("user-1").claim("roles", roles).build();
        return new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(roles.toArray(String[]::new)));
    }

    private static Set<String> names(Collection<? extends GrantedAuthority> authorities) {
        return authorities.stream().map(GrantedAuthority::getAuthority).collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
