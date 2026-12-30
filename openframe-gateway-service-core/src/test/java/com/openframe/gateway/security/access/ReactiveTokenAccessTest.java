package com.openframe.gateway.security.access;

import com.openframe.access.AccessLookupException;
import com.openframe.access.AccessRefusedException;
import com.openframe.access.UnknownUserException;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessUnavailableException;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.authentication.BadCredentialsException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Set;

import static com.openframe.gateway.security.access.Tokens.SUPER_TENANT;
import static com.openframe.gateway.security.access.Tokens.TENANT;
import static com.openframe.gateway.security.access.Tokens.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReactiveTokenAccessTest {

    @Mock private ReactiveAccessResolver resolver;

    private ReactiveTokenAccess tokenAccess() {
        return new ReactiveTokenAccess(resolver, SUPER_TENANT);
    }

    @Test
    void aPerson_getsTheirStoredAccess() {
        Access.WithRole stored = Access.staff(BuiltInRole.TECHNICIAN);
        when(resolver.resolveUser(PrincipalType.STAFF, TENANT, USER)).thenReturn(Mono.just(stored));

        assertThat(tokenAccess().resolve(Tokens.person(TENANT, "ADMIN")).block()).isSameAs(stored);
    }

    @Test
    void aDevice_hasNoRoleNoCustomersAndNoLookup() {
        assertThat(tokenAccess().resolve(Tokens.device()).block())
                .isEqualTo(Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of())));
        verifyNoInteractions(resolver);
    }

    @Test
    void aDeviceTokenNamingAPerson_isRefused() {
        StepVerifier.create(tokenAccess().resolve(Tokens.base("AGENT").claim("userId", USER).build()))
                .expectError(BadCredentialsException.class)
                .verify();
    }

    @Test
    void aTokenWithoutATenant_isRefused() {
        StepVerifier.create(tokenAccess().resolve(Tokens.base("ADMIN").claim("userId", USER).build()))
                .expectError(BadCredentialsException.class)
                .verify();
    }

    @Test
    void aSuperTenantAdminUnknownHere_isAdmin() {
        when(resolver.resolveUser(PrincipalType.STAFF, SUPER_TENANT, USER))
                .thenReturn(Mono.error(new UnknownUserException(USER)));

        assertThat(tokenAccess().resolve(Tokens.person(SUPER_TENANT, "ADMIN")).block())
                .isEqualTo(Access.staff(BuiltInRole.ADMIN));
    }

    @Test
    void anUnknownPersonOfThisTenant_isRefused() {
        UnknownUserException unknown = new UnknownUserException(USER);
        when(resolver.resolveUser(PrincipalType.STAFF, TENANT, USER)).thenReturn(Mono.error(unknown));

        StepVerifier.create(tokenAccess().resolve(Tokens.person(TENANT, "ADMIN")))
                .expectErrorSatisfies(error -> assertThat(error).isSameAs(unknown))
                .verify();
    }

    @Test
    void anInactivePerson_staysARefusal() {
        when(resolver.resolveUser(PrincipalType.STAFF, TENANT, USER))
                .thenReturn(Mono.error(new AccessRefusedException("user is not active: " + USER)));

        StepVerifier.create(tokenAccess().resolve(Tokens.person(TENANT, "ADMIN")))
                .expectError(AccessRefusedException.class)
                .verify();
    }

    @Test
    void aStoreFailure_isUnavailableNotARefusal() {
        when(resolver.resolveUser(PrincipalType.STAFF, TENANT, USER)).thenReturn(Mono.error(
                new AccessLookupException("Access lookup failed", new DataAccessResourceFailureException("down"))));

        StepVerifier.create(tokenAccess().resolve(Tokens.person(TENANT, "ADMIN")))
                .expectError(AccessUnavailableException.class)
                .verify();
    }
}
