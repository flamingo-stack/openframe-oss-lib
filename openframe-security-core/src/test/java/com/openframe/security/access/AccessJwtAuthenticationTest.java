package com.openframe.security.access;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessJwtAuthenticationTest {

    private static final Jwt JWT = Jwt.withTokenValue("token").header("alg", "none").subject("person-1").build();

    @Test
    void keepsTheTokenAndItsName() {
        Access access = Access.staff(BuiltInRole.TECHNICIAN);

        AccessJwtAuthentication authentication = new AccessJwtAuthentication(legacy("ADMIN"), access);

        assertThat(authentication.getToken()).isSameAs(JWT);
        assertThat(authentication.getPrincipal()).isSameAs(JWT);
        assertThat(authentication.getName()).isEqualTo("person-1");
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getAccess()).isSameAs(access);
    }

    @Test
    void aTechnicianWhoseTokenSaysAdmin_isNotAdmin() {
        JwtAuthenticationToken today = legacy("ADMIN", "OWNER", "SCOPE_openid");

        Access technician = Access.staff(BuiltInRole.TECHNICIAN);

        AccessJwtAuthentication authentication = new AccessJwtAuthentication(today, technician);

        assertThat(names(authentication))
                .contains("SCOPE_openid", PrincipalType.STAFF.authority())
                .containsAll(Access.staff(BuiltInRole.TECHNICIAN).authorities())
                .doesNotContain("ADMIN", "OWNER")
                .doesNotHaveDuplicates();
    }

    @Test
    void aRolesClaimNamingACatalogueAuthority_grantsNothing() {
        AccessJwtAuthentication authentication =
                new AccessJwtAuthentication(legacy(Permissions.OWNERSHIP_TRANSFER, "STAFF"),
                        Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of())));

        assertThat(names(authentication)).containsExactlyInAnyOrder("AGENT", PrincipalType.DEVICE.authority());
    }

    @Test
    void anOwnerKeepsTodaysRolesAndTheFactor() {
        List<GrantedAuthority> today = new ArrayList<>(AuthorityUtils.createAuthorityList("ADMIN", "OWNER"));
        today.add(FactorGrantedAuthority.fromAuthority(FactorGrantedAuthority.BEARER_AUTHORITY));

        JwtAuthenticationToken token = new JwtAuthenticationToken(JWT, today, "person-1");

        AccessJwtAuthentication authentication = new AccessJwtAuthentication(token, Access.staff(BuiltInRole.OWNER));

        assertThat(names(authentication)).contains("ADMIN", "OWNER", FactorGrantedAuthority.BEARER_AUTHORITY,
                Permissions.OWNERSHIP_TRANSFER);
    }

    @Test
    void differentAccess_isNotEqual() {
        Access access = Access.staff(BuiltInRole.TECHNICIAN);
        AccessJwtAuthentication technician = new AccessJwtAuthentication(legacy(), access);

        assertThat(technician)
                .isEqualTo(new AccessJwtAuthentication(legacy(), Access.staff(BuiltInRole.TECHNICIAN)))
                .hasSameHashCodeAs(new AccessJwtAuthentication(legacy(), Access.staff(BuiltInRole.TECHNICIAN)))
                .isNotEqualTo(new AccessJwtAuthentication(legacy(), Access.staff(BuiltInRole.READ_ONLY)));
    }

    @Test
    void withoutAccess_isRejected() {
        assertThatThrownBy(() -> new AccessJwtAuthentication(legacy(), null)).isInstanceOf(NullPointerException.class);
    }

    /** Spring Security rebuilds an authentication through toBuilder() only when its own class declares it. */
    @Test
    void isFinalAndNeverRebuiltAsAPlainToken() {
        assertThat(Modifier.isFinal(AccessJwtAuthentication.class.getModifiers())).isTrue();
        assertThat(Arrays.stream(AccessJwtAuthentication.class.getDeclaredMethods()).map(Method::getName))
                .doesNotContain("toBuilder");
    }

    private static JwtAuthenticationToken legacy(String... authorities) {
        return new JwtAuthenticationToken(JWT, AuthorityUtils.createAuthorityList(authorities), "person-1");
    }

    private static List<String> names(AccessJwtAuthentication authentication) {
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList();
    }

    @Test
    void withTheGatewaysRolePrefix_theDerivedRolesCarryIt() {
        JwtAuthenticationToken today = legacy("ROLE_ADMIN", "SCOPE_openid");

        AccessJwtAuthentication owner = new AccessJwtAuthentication(today, Access.staff(BuiltInRole.OWNER), "ROLE_");

        assertThat(names(owner))
                .contains("ROLE_ADMIN", "ROLE_OWNER", "SCOPE_openid", Permissions.OWNERSHIP_TRANSFER,
                        Permissions.DEVICES_MANAGE)
                .doesNotContain("ADMIN", "OWNER", "ROLE_" + Permissions.DEVICES_MANAGE);
    }

    @Test
    void withTheGatewaysRolePrefix_aTechnicianWhoseTokenSaysAdminIsNotAdmin() {
        JwtAuthenticationToken today = legacy("ROLE_ADMIN", "ROLE_OWNER");

        AccessJwtAuthentication technician =
                new AccessJwtAuthentication(today, Access.staff(BuiltInRole.TECHNICIAN), "ROLE_");

        assertThat(names(technician)).doesNotContain("ROLE_ADMIN", "ROLE_OWNER").contains(Permissions.DEVICES_MANAGE);
    }

    @Test
    void withTheGatewaysRolePrefix_aDeviceIsAgent() {
        AccessJwtAuthentication device = new AccessJwtAuthentication(legacy("ROLE_AGENT"),
                Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of())), "ROLE_");

        assertThat(names(device)).containsExactlyInAnyOrder("ROLE_AGENT", PrincipalType.DEVICE.authority());
    }
}
