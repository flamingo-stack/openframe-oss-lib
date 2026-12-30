package com.openframe.gateway.security.access;

import com.openframe.access.AccessLookupException;
import com.openframe.access.AccessRefusedException;
import com.openframe.access.UnknownUserException;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.Role;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.reactive.repository.access.ReactiveRoleRepository;
import com.openframe.data.reactive.repository.user.ReactiveUserRepository;
import com.openframe.security.access.Access;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.Level;
import com.openframe.security.access.PrincipalType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReactiveAccessResolverTest {

    private static final String TENANT = "tenant-a";

    @Mock private ReactiveUserRepository users;
    @Mock private ReactiveRoleRepository roles;

    private ReactiveAccessResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new ReactiveAccessResolver(users, roles);
    }

    @Test
    void aPersonWithoutAnAssignment_isTodaysAdminAndIsCached() {
        when(users.findByTenantIdAndId(TENANT, "u-1")).thenReturn(Mono.just(legacy("u-1", UserRole.ADMIN)));

        Access.WithRole first = resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();
        Access.WithRole second = resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();

        assertThat(first).isEqualTo(Access.staff(BuiltInRole.ADMIN)).isSameAs(second);
        verify(users, times(1)).findByTenantIdAndId(TENANT, "u-1");
        verify(roles, never()).findByTenantIdAndId(anyString(), anyString());
    }

    @Test
    void theOwner_isOwner() {
        when(users.findByTenantIdAndId(TENANT, "u-1")).thenReturn(Mono.just(legacy("u-1", UserRole.OWNER)));

        assertThat(resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block())
                .isEqualTo(Access.staff(BuiltInRole.OWNER));
    }

    @Test
    void aTechnician_getsTheTenantsEditOfTheRoleAndTheirCustomers() {
        User technician = assigned("u-1", "TECHNICIAN", ScopeAssignment.builder()
                .type(ScopeType.ORGANIZATIONS).organizationIds(List.of("org-1")).build());
        Role edited = Role.builder().id("r-1").tenantId(TENANT).overrides("TECHNICIAN")
                .levels(Map.of("DEVICES", "VIEW")).build();
        when(users.findByTenantIdAndId(TENANT, "u-1")).thenReturn(Mono.just(technician));
        when(roles.findByTenantIdAndOverrides(TENANT, "TECHNICIAN")).thenReturn(Mono.just(edited));

        Access.WithRole access = resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();

        assertThat(access.roleId()).isEqualTo("TECHNICIAN");
        assertThat(access.levels().level(Area.DEVICES)).isEqualTo(Level.VIEW);
        assertThat(access.levels().level(Area.TICKETS)).isEqualTo(Level.MANAGE);
        assertThat(access.scope().organizationIds()).containsExactly("org-1");
    }

    @Test
    void aTechnicianWithoutAnEdit_getsTheTemplate() {
        when(users.findByTenantIdAndId(TENANT, "u-1")).thenReturn(Mono.just(assigned("u-1", "TECHNICIAN", null)));
        when(roles.findByTenantIdAndOverrides(TENANT, "TECHNICIAN")).thenReturn(Mono.empty());

        assertThat(resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block().levels())
                .isEqualTo(BuiltInRole.TECHNICIAN.getTemplateLevels());
    }

    @Test
    void aCustomRole_isReadFromTheStore() {
        Role custom = Role.builder().id("r-9").tenantId(TENANT).levels(Map.of("TICKETS", "VIEW")).build();
        when(users.findByTenantIdAndId(TENANT, "u-1")).thenReturn(Mono.just(assigned("u-1", "r-9", null)));
        when(roles.findByTenantIdAndId(TENANT, "r-9")).thenReturn(Mono.just(custom));

        Access.WithRole access = resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();

        assertThat(access.roleId()).isEqualTo("r-9");
        assertThat(access.levels().asMap()).isEqualTo(Map.of(Area.TICKETS, Level.VIEW));
    }

    @Test
    void aCustomRoleThatIsGone_grantsNothingButSignsNobodyOut() {
        when(users.findByTenantIdAndId(TENANT, "u-1")).thenReturn(Mono.just(assigned("u-1", "r-gone", null)));
        when(roles.findByTenantIdAndId(TENANT, "r-gone")).thenReturn(Mono.empty());

        Access.WithRole access = resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();

        assertThat(access.levels().asMap()).isEmpty();
    }

    @Test
    void anAdminAssignment_readsNoRole() {
        when(users.findByTenantIdAndId(TENANT, "u-1")).thenReturn(Mono.just(assigned("u-1", "ADMIN", null)));

        assertThat(resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block())
                .isEqualTo(Access.staff(BuiltInRole.ADMIN));
        verify(roles, never()).findByTenantIdAndOverrides(anyString(), anyString());
    }

    @Test
    void anUnknownPerson_isAnUnknownUser() {
        when(users.findByTenantIdAndId(TENANT, "u-1")).thenReturn(Mono.empty());

        StepVerifier.create(resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1"))
                .expectError(UnknownUserException.class)
                .verify();
    }

    @Test
    void anInactivePerson_isRefused() {
        User removed = legacy("u-1", UserRole.ADMIN);
        removed.setStatus(UserStatus.DELETED);
        when(users.findByTenantIdAndId(TENANT, "u-1")).thenReturn(Mono.just(removed));

        StepVerifier.create(resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1"))
                .expectError(AccessRefusedException.class)
                .verify();
    }

    @Test
    void aStoreFailure_isALookupFailureAndIsNotCached() {
        when(users.findByTenantIdAndId(TENANT, "u-1"))
                .thenReturn(Mono.error(new DataAccessResourceFailureException("mongo down")))
                .thenReturn(Mono.just(legacy("u-1", UserRole.ADMIN)));

        StepVerifier.create(resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1"))
                .expectErrorSatisfies(failure -> assertThat(failure).isInstanceOf(AccessLookupException.class)
                        .hasCauseInstanceOf(DataAccessResourceFailureException.class))
                .verify();
        assertThat(resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block())
                .isEqualTo(Access.staff(BuiltInRole.ADMIN));
    }

    @Test
    void evictUser_andEvictTenant_dropTheCachedAccess() {
        when(users.findByTenantIdAndId(TENANT, "u-1")).thenReturn(Mono.just(legacy("u-1", UserRole.ADMIN)));
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();

        resolver.evictUser(TENANT, "u-1");
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();
        resolver.evictTenant(TENANT);
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();
        resolver.evictTenant("tenant-b");
        resolver.evictUser(TENANT, "u-2");
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();

        verify(users, times(3)).findByTenantIdAndId(TENANT, "u-1");
    }

    @Test
    void anEvictionDuringALoad_keepsThatLoadOutOfTheCache() {
        Sinks.One<User> slowRead = Sinks.one();
        when(users.findByTenantIdAndId(TENANT, "u-1"))
                .thenReturn(slowRead.asMono())
                .thenReturn(Mono.just(legacy("u-1", UserRole.ADMIN)));
        CompletableFuture<Access.WithRole> inFlight =
                resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").toFuture();

        resolver.evictUser(TENANT, "u-1");
        slowRead.tryEmitValue(legacy("u-1", UserRole.ADMIN));
        assertThat(inFlight.join()).isEqualTo(Access.staff(BuiltInRole.ADMIN));
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1").block();

        verify(users, times(2)).findByTenantIdAndId(TENANT, "u-1");
    }

    private static User legacy(String id, UserRole role) {
        return User.builder().id(id).tenantId(TENANT).status(UserStatus.ACTIVE)
                .roles(new ArrayList<>(List.of(role))).build();
    }

    private static User assigned(String id, String roleId, ScopeAssignment scope) {
        return User.builder().id(id).tenantId(TENANT).status(UserStatus.ACTIVE)
                .access(AccessAssignment.builder().roleId(roleId).scope(scope).build()).build();
    }
}
