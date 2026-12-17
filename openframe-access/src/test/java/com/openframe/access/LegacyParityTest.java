package com.openframe.access;

import com.openframe.data.document.access.Role;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.PrincipalType;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * For every person without an assignment, enforcing the resolved access gives the same legacy roles as today's
 * token, and only adds authorities: nothing a check accepts today is lost.
 */
class LegacyParityTest {

    private static final RoleLookup NO_ROLES = new RoleLookup() {
        @Override
        public Optional<Role> byId(String tenantId, String roleId) {
            return Optional.empty();
        }

        @Override
        public Optional<Role> overrideOf(String tenantId, String builtInRoleId) {
            return Optional.empty();
        }
    };

    @ParameterizedTest
    @MethodSource("todaysPeople")
    void legacyPerson_resolvedRolesAreTheTokensRoles(List<UserRole> stored, List<String> tokenRoles) {
        Access access = AccessMapper.forUser(PrincipalType.STAFF, user(stored), NO_ROLES);

        assertThat(LegacyRoles.of(access)).containsExactlyInAnyOrderElementsOf(tokenRoles);
    }

    @ParameterizedTest
    @MethodSource("todaysPeople")
    void legacyPerson_enforcingLosesNoAuthority(List<UserRole> stored, List<String> tokenRoles) {
        Access access = AccessMapper.forUser(PrincipalType.STAFF, user(stored), NO_ROLES);
        List<String> today = new ArrayList<>(tokenRoles);
        today.add("SCOPE_openid");
        JwtAuthenticationToken legacy = new JwtAuthenticationToken(jwt(), AuthorityUtils.createAuthorityList(today));

        AccessJwtAuthentication enforced = new AccessJwtAuthentication(legacy, access);

        assertThat(enforced.getAuthorities()).extracting(GrantedAuthority::getAuthority).containsAll(today);
    }

    private static Stream<Arguments> todaysPeople() {
        return Stream.of(
                arguments(Named.of("owner", List.of(UserRole.OWNER, UserRole.ADMIN)), List.of("ADMIN", "OWNER")),
                arguments(Named.of("admin", List.of(UserRole.ADMIN)), List.of("ADMIN")),
                arguments(Named.of("no role", List.of()), List.of()));
    }

    private static User user(List<UserRole> roles) {
        return User.builder().id("user-1").tenantId("tenant-a").status(UserStatus.ACTIVE)
                .roles(new ArrayList<>(roles)).build();
    }

    private static Jwt jwt() {
        return Jwt.withTokenValue("token").header("alg", "none").subject("person@example.com").build();
    }
}
