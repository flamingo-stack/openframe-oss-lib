package com.openframe.access;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessUnavailableException;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TokenAccessTest {

    private static final String TENANT = "tenant-a";
    private static final String SUPER_TENANT = "flamingo";
    private static final String USER = "user-1";

    @Mock private AccessResolver resolver;

    @Test
    void personToken_getsThePersonsAccessFromTheStore() {
        Access.WithRole stored = Access.staff(BuiltInRole.TECHNICIAN);
        when(resolver.resolveUser(PrincipalType.STAFF, TENANT, USER)).thenReturn(stored);

        Access access = tokenAccess(SUPER_TENANT).resolve(person(TENANT, List.of("ADMIN")));

        assertThat(access).isSameAs(stored);
    }

    @Test
    void deviceToken_isADeviceWithoutARoleOrCustomersAndNoLookup() {
        Access access = tokenAccess(SUPER_TENANT).resolve(token(claims -> claims
                .subject("client-1").claim("machine_id", "machine-1").claim("roles", List.of("AGENT"))));

        assertThat(access).isEqualTo(Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of())));
        verifyNoInteractions(resolver);
    }

    @Test
    void deviceTokenThatAlsoNamesAPerson_isRefused() {
        TokenAccess tokenAccess = tokenAccess(SUPER_TENANT);

        assertThatThrownBy(() -> tokenAccess.resolve(token(claims -> claims
                .claim("tenant_id", TENANT).claim("userId", USER).claim("roles", List.of("AGENT", "ADMIN")))))
                .isInstanceOf(BadCredentialsException.class);
        verifyNoInteractions(resolver);
    }

    @Test
    void superTenantAdminNotInThisTenant_isAdmin() {
        when(resolver.resolveUser(PrincipalType.STAFF, SUPER_TENANT, USER)).thenThrow(new UnknownUserException(USER));

        Access access = tokenAccess(SUPER_TENANT).resolve(person(SUPER_TENANT, List.of("ADMIN", "OWNER")));

        assertThat(access).isEqualTo(Access.staff(BuiltInRole.ADMIN));
    }

    @Test
    void superTenantPersonOnItsOwnTenant_getsTheirOwnRole() {
        Access.WithRole stored = Access.staff(BuiltInRole.READ_ONLY);
        when(resolver.resolveUser(PrincipalType.STAFF, SUPER_TENANT, USER)).thenReturn(stored);

        Access access = tokenAccess(SUPER_TENANT).resolve(person(SUPER_TENANT, List.of("ADMIN")));

        assertThat(access).isSameAs(stored);
    }

    @Test
    void superTenantTokenWithoutAdmin_isRefusedWhenUnknown() {
        UnknownUserException unknown = new UnknownUserException(USER);
        when(resolver.resolveUser(PrincipalType.STAFF, SUPER_TENANT, USER)).thenThrow(unknown);
        TokenAccess tokenAccess = tokenAccess(SUPER_TENANT);

        assertThatThrownBy(() -> tokenAccess.resolve(person(SUPER_TENANT, List.of()))).isSameAs(unknown);
    }

    @Test
    void unknownPersonOfThisTenant_isRefused() {
        UnknownUserException unknown = new UnknownUserException(USER);
        when(resolver.resolveUser(PrincipalType.STAFF, TENANT, USER)).thenThrow(unknown);
        TokenAccess tokenAccess = tokenAccess(SUPER_TENANT);

        assertThatThrownBy(() -> tokenAccess.resolve(person(TENANT, List.of("ADMIN")))).isSameAs(unknown);
    }

    @Test
    void withoutASuperTenantConfigured_anUnknownPersonIsRefused() {
        UnknownUserException unknown = new UnknownUserException(USER);
        when(resolver.resolveUser(PrincipalType.STAFF, SUPER_TENANT, USER)).thenThrow(unknown);
        TokenAccess tokenAccess = tokenAccess("");

        assertThatThrownBy(() -> tokenAccess.resolve(person(SUPER_TENANT, List.of("ADMIN")))).isSameAs(unknown);
    }

    @Test
    void tokenWithoutAUser_isRefused() {
        TokenAccess tokenAccess = tokenAccess(SUPER_TENANT);

        assertThatThrownBy(() -> tokenAccess.resolve(token(claims -> claims
                .subject("someone").claim("tenant_id", TENANT).claim("roles", List.of("ADMIN")))))
                .isInstanceOf(BadCredentialsException.class);
        verifyNoInteractions(resolver);
    }

    @Test
    void tokenWithoutATenant_isRefused() {
        TokenAccess tokenAccess = tokenAccess(SUPER_TENANT);

        assertThatThrownBy(() -> tokenAccess.resolve(token(claims -> claims.claim("userId", USER))))
                .isInstanceOf(BadCredentialsException.class);
        verifyNoInteractions(resolver);
    }

    @Test
    void inactivePerson_staysARefusal() {
        AccessRefusedException refused = new AccessRefusedException("user is not active: " + USER);
        when(resolver.resolveUser(PrincipalType.STAFF, TENANT, USER)).thenThrow(refused);
        TokenAccess tokenAccess = tokenAccess(SUPER_TENANT);

        assertThatThrownBy(() -> tokenAccess.resolve(person(TENANT, List.of("ADMIN")))).isSameAs(refused);
    }

    @Test
    void storeFailure_isUnavailableNotARefusal() {
        AccessLookupException failure = new AccessLookupException("Access lookup failed", new IllegalStateException());
        when(resolver.resolveUser(PrincipalType.STAFF, TENANT, USER)).thenThrow(failure);
        TokenAccess tokenAccess = tokenAccess(SUPER_TENANT);

        assertThatThrownBy(() -> tokenAccess.resolve(person(TENANT, List.of("ADMIN"))))
                .isInstanceOf(AccessUnavailableException.class)
                .hasCause(failure);
    }

    private TokenAccess tokenAccess(String superTenantId) {
        return new TokenAccess(resolver, superTenantId);
    }

    private static Jwt person(String tenantId, List<String> roles) {
        return token(claims -> claims.subject("person@example.com").claim("userId", USER)
                .claim("tenant_id", tenantId).claim("roles", roles));
    }

    private static Jwt token(Consumer<Jwt.Builder> claims) {
        Jwt.Builder builder = Jwt.withTokenValue("token").header("alg", "none");
        claims.accept(builder);
        return builder.build();
    }
}
