package com.openframe.access;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.Role;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.Access;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.PrincipalType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccessResolverTest {

    private static final String TENANT = "tenant-a";
    /** Real time: the mapper itself checks a key's expiry against the system clock. */
    private static final Instant NOW = Instant.now();

    @Mock private UserRepository users;
    @Mock private ApiKeyRepository apiKeys;
    @Mock private RoleRepository roles;

    private AccessResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new AccessResolver(users, apiKeys, roles);
    }

    @Test
    void resolveUser_isReadOnceAndThenCached() {
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));

        Access.WithRole first = resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");
        Access.WithRole second = resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");

        assertThat(first).isEqualTo(Access.staff(BuiltInRole.ADMIN)).isSameAs(second);
        verify(users, times(1)).findById("u-1");
    }

    @Test
    void resolveUser_staffAndMingoAreCachedApart() {
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));

        Access.WithRole staff = resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");
        Access.WithRole mingo = resolver.resolveUser(PrincipalType.MINGO, TENANT, "u-1");

        assertThat(staff.type()).isEqualTo(PrincipalType.STAFF);
        assertThat(mingo.type()).isEqualTo(PrincipalType.MINGO);
    }

    @Test
    void resolveUser_aPersonOfAnotherTenantOrUnknownIsRefused() {
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", "tenant-b", UserRole.ADMIN)));
        when(users.findById("u-2")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1"))
                .isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-2"))
                .isInstanceOf(AccessRefusedException.class);
    }

    @Test
    void resolveUser_aDatastoreErrorIsAnOutageAndIsNotCached() {
        when(users.findById("u-1"))
                .thenThrow(new DataAccessResourceFailureException("mongo down"))
                .thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));

        assertThatThrownBy(() -> resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1"))
                .isInstanceOf(AccessLookupException.class)
                .hasCauseInstanceOf(DataAccessResourceFailureException.class);
        assertThat(resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1")).isEqualTo(Access.staff(BuiltInRole.ADMIN));
    }

    @Test
    void resolveApiKey_checksTheKeyAgainstItsOwner() {
        when(apiKeys.findById("k-1")).thenReturn(Optional.of(key("k-1", TENANT, "u-1")));
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.OWNER)));

        Access.WithRole key = resolver.resolveApiKey(TENANT, "k-1");

        assertThat(key.type()).isEqualTo(PrincipalType.API_KEY);
        assertThat(key.roleId()).isEqualTo("ADMIN");
    }

    @Test
    void resolveApiKey_aKeyOfAnotherTenantOrUnknownIsRefused() {
        when(apiKeys.findById("k-1")).thenReturn(Optional.of(key("k-1", "tenant-b", "u-1")));
        when(apiKeys.findById("k-2")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolveApiKey(TENANT, "k-1")).isInstanceOf(AccessRefusedException.class);
        assertThatThrownBy(() -> resolver.resolveApiKey(TENANT, "k-2")).isInstanceOf(AccessRefusedException.class);
    }

    @Test
    void evictUser_dropsThePersonAndTheTenantsKeysOnly() {
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));
        when(users.findById("u-2")).thenReturn(Optional.of(user("u-2", TENANT, UserRole.ADMIN)));
        when(apiKeys.findById("k-1")).thenReturn(Optional.of(key("k-1", TENANT, "u-2")));
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-2");
        resolver.resolveApiKey(TENANT, "k-1");

        resolver.evictUser(TENANT, "u-1");
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-2");
        resolver.resolveApiKey(TENANT, "k-1");

        verify(users, times(2)).findById("u-1");
        verify(users, times(3)).findById("u-2");
        verify(apiKeys, times(2)).findById("k-1");
    }

    @Test
    void evictTenant_dropsEverythingOfThatTenantOnly() {
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));
        when(users.findById("u-9")).thenReturn(Optional.of(user("u-9", "tenant-b", UserRole.ADMIN)));
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");
        resolver.resolveUser(PrincipalType.STAFF, "tenant-b", "u-9");

        resolver.evictTenant(TENANT);
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");
        resolver.resolveUser(PrincipalType.STAFF, "tenant-b", "u-9");

        verify(users, times(2)).findById("u-1");
        verify(users, times(1)).findById("u-9");
    }

    @Test
    void storedRolesAreReadByTenant() {
        Role custom = Role.builder().id("r-1").tenantId(TENANT).build();
        Role technician = Role.builder().id("r-2").tenantId(TENANT).overrides("TECHNICIAN").build();
        when(roles.findByTenantIdAndId(TENANT, "r-1")).thenReturn(Optional.of(custom));
        when(roles.findByTenantIdAndOverrides(TENANT, "TECHNICIAN")).thenReturn(Optional.of(technician));

        assertThat(resolver.byId(TENANT, "r-1")).contains(custom);
        assertThat(resolver.overrideOf(TENANT, "TECHNICIAN")).contains(technician);
    }

    @Test
    void resolveApiKey_aKeyOfAnotherTenantIsRefusedEvenWithAnActiveOwnerThere() {
        when(apiKeys.findById("k-1")).thenReturn(Optional.of(key("k-1", "tenant-b", "u-1")));
        org.mockito.Mockito.lenient().when(users.findById("u-1"))
                .thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));

        assertThatThrownBy(() -> resolver.resolveApiKey(TENANT, "k-1"))
                .isInstanceOf(AccessRefusedException.class)
                .hasMessageContaining("API key not found");
    }

    @Test
    void resolveApiKeyWithOwner_namesTheStoredOwner() {
        when(apiKeys.findById("k-1")).thenReturn(Optional.of(key("k-1", TENANT, "u-1")));
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));

        AccessResolver.ApiKeyAccess key = resolver.resolveApiKeyWithOwner(TENANT, "k-1");

        assertThat(key.getKeyId()).isEqualTo("k-1");
        assertThat(key.getOwnerId()).isEqualTo("u-1");
        assertThat(key.getAccess().type()).isEqualTo(PrincipalType.API_KEY);
    }

    @Test
    void resolveApiKey_aKeyExpiringBeforeTheTtlIsReadAgainOnceItExpired() {
        AtomicLong nanos = new AtomicLong();
        MutableClock clock = new MutableClock(NOW);
        AccessResolver timed = new AccessResolver(users, apiKeys, roles, clock, nanos::get);
        ApiKey expiring = key("k-1", TENANT, "u-1");
        expiring.setExpiresAt(NOW.plusSeconds(10));
        when(apiKeys.findById("k-1")).thenReturn(Optional.of(expiring));
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));
        timed.resolveApiKey(TENANT, "k-1");

        advance(nanos, clock, Duration.ofSeconds(9));
        timed.resolveApiKey(TENANT, "k-1");
        verify(apiKeys, times(1)).findById("k-1");

        advance(nanos, clock, Duration.ofSeconds(2));
        timed.resolveApiKey(TENANT, "k-1");
        verify(apiKeys, times(2)).findById("k-1");
    }

    @Test
    void resolveApiKey_aKeyExpiringAfterTheTtlStaysAtMostTheTtl() {
        AtomicLong nanos = new AtomicLong();
        MutableClock clock = new MutableClock(NOW);
        AccessResolver timed = new AccessResolver(users, apiKeys, roles, clock, nanos::get);
        ApiKey longLived = key("k-1", TENANT, "u-1");
        longLived.setExpiresAt(NOW.plus(Duration.ofDays(30)));
        when(apiKeys.findById("k-1")).thenReturn(Optional.of(longLived));
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));
        timed.resolveApiKey(TENANT, "k-1");

        advance(nanos, clock, AccessResolver.TTL.minusSeconds(1));
        timed.resolveApiKey(TENANT, "k-1");
        advance(nanos, clock, Duration.ofSeconds(2));
        timed.resolveApiKey(TENANT, "k-1");

        verify(apiKeys, times(2)).findById("k-1");
    }

    @Test
    void resolveUser_aPersonStaysTheTtlAndNoLonger() {
        AtomicLong nanos = new AtomicLong();
        MutableClock clock = new MutableClock(NOW);
        AccessResolver timed = new AccessResolver(users, apiKeys, roles, clock, nanos::get);
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));
        timed.resolveUser(PrincipalType.STAFF, TENANT, "u-1");

        advance(nanos, clock, AccessResolver.TTL.minusSeconds(1));
        timed.resolveUser(PrincipalType.STAFF, TENANT, "u-1");
        advance(nanos, clock, Duration.ofSeconds(2));
        timed.resolveUser(PrincipalType.STAFF, TENANT, "u-1");

        verify(users, times(2)).findById("u-1");
    }

    @Test
    void untilKeyExpiry_anAlreadyExpiredEntryIsNotKept() {
        AccessResolver.UntilKeyExpiry expiry = new AccessResolver.UntilKeyExpiry(new MutableClock(NOW));
        AccessResolver.Entry expired =
                new AccessResolver.Entry(Access.staff(BuiltInRole.ADMIN), "u-1", NOW.minusSeconds(1), 0);

        assertThat(expiry.expireAfterCreate(null, expired, 0)).isZero();
        assertThat(expiry.expireAfterUpdate(null, expired, 0, 5)).isZero();
        assertThat(expiry.expireAfterRead(null, expired, 0, 5)).isEqualTo(5);
    }

    @Test
    void anEvictionDuringALoad_keepsThatLoadOutOfTheCache() throws Exception {
        CountDownLatch loading = new CountDownLatch(1);
        CountDownLatch evicted = new CountDownLatch(1);
        when(users.findById("u-1"))
                .thenAnswer(invocation -> {
                    loading.countDown();
                    evicted.await(5, TimeUnit.SECONDS);
                    return Optional.of(user("u-1", TENANT, UserRole.ADMIN));
                })
                .thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Access.WithRole> inFlight =
                    executor.submit(() -> resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1"));
            assertThat(loading.await(5, TimeUnit.SECONDS)).isTrue();
            resolver.evictUser(TENANT, "u-1");
            evicted.countDown();
            inFlight.get(5, TimeUnit.SECONDS);

            resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");
            resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");
        } finally {
            executor.shutdownNow();
        }

        verify(users, times(2)).findById("u-1");
    }

    @Test
    void aRequestAfterAnEviction_neverAnswersTheLoadTheEvictionOverlapped() throws Exception {
        CountDownLatch loading = new CountDownLatch(1);
        CountDownLatch evicted = new CountDownLatch(1);
        when(users.findById("u-1"))
                .thenAnswer(invocation -> {
                    loading.countDown();
                    evicted.await(5, TimeUnit.SECONDS);
                    return Optional.of(user("u-1", TENANT, UserRole.ADMIN));
                })
                .thenReturn(Optional.of(user("u-1", TENANT, UserRole.OWNER)));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Access.WithRole> beforeEviction =
                    executor.submit(() -> resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1"));
            assertThat(loading.await(5, TimeUnit.SECONDS)).isTrue();
            resolver.evictUser(TENANT, "u-1");
            // waits for the slow load already in flight for the same person
            Future<Access.WithRole> afterEviction =
                    executor.submit(() -> resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1"));
            Thread.sleep(100);
            evicted.countDown();

            assertThat(beforeEviction.get(5, TimeUnit.SECONDS)).isEqualTo(Access.staff(BuiltInRole.ADMIN));
            assertThat(afterEviction.get(5, TimeUnit.SECONDS)).isEqualTo(Access.staff(BuiltInRole.OWNER));
            assertThat(resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1"))
                    .isEqualTo(Access.staff(BuiltInRole.OWNER));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void anEvictionOfAnotherTenant_keepsThisTenantCached() {
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");

        resolver.evictTenant("tenant-b");
        resolver.resolveUser(PrincipalType.STAFF, TENANT, "u-1");

        verify(users, times(1)).findById("u-1");
    }

    @Test
    void preloadUsers_readsThePeopleAndEachRoleOnce_thenEveryoneIsAnsweredFromTheCache() {
        // setup
        User technician = assigned("u-1", "TECHNICIAN");
        User colleague = assigned("u-2", "TECHNICIAN");
        User custom = assigned("u-3", "r-1");
        User admin = user("u-4", TENANT, UserRole.ADMIN);
        List<String> ids = List.of("u-1", "u-2", "u-3", "u-4");
        when(users.findByTenantIdAndIdIn(TENANT, ids)).thenReturn(List.of(technician, colleague, custom, admin));

        // execution
        resolver.preloadUsers(PrincipalType.MINGO, TENANT, ids);
        List<String> roleIds = ids.stream()
                .map(id -> resolver.resolveUser(PrincipalType.MINGO, TENANT, id).roleId()).toList();

        // verifications
        assertThat(roleIds).containsExactly("TECHNICIAN", "TECHNICIAN", "r-1", "ADMIN");
        verify(users, never()).findById(anyString());
        verify(roles, times(1)).findByTenantIdAndOverrides(TENANT, "TECHNICIAN");
        verify(roles, times(1)).findByTenantIdAndId(TENANT, "r-1");
    }

    @Test
    void preloadUsers_answersAsTheSingleLookupDoes() {
        // setup
        User scoped = assigned("u-1", "TECHNICIAN");
        when(users.findByTenantIdAndIdIn(TENANT, List.of("u-1"))).thenReturn(List.of(scoped));
        when(users.findById("u-1")).thenReturn(Optional.of(scoped));
        AccessResolver single = new AccessResolver(users, apiKeys, roles);

        // execution
        resolver.preloadUsers(PrincipalType.MINGO, TENANT, List.of("u-1"));
        Access.WithRole preloaded = resolver.resolveUser(PrincipalType.MINGO, TENANT, "u-1");

        // verifications
        assertThat(preloaded).isEqualTo(single.resolveUser(PrincipalType.MINGO, TENANT, "u-1"));
    }

    @Test
    void preloadUsers_someoneAlreadyCached_onlyTheOthersAreRead() {
        // setup
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));
        resolver.resolveUser(PrincipalType.MINGO, TENANT, "u-1");
        when(users.findByTenantIdAndIdIn(TENANT, List.of("u-2")))
                .thenReturn(List.of(user("u-2", TENANT, UserRole.ADMIN)));

        // execution
        resolver.preloadUsers(PrincipalType.MINGO, TENANT, List.of("u-1", "u-2", "u-2"));
        resolver.preloadUsers(PrincipalType.MINGO, TENANT, List.of("u-1", "u-2"));

        // verifications
        verify(users, times(1)).findByTenantIdAndIdIn(TENANT, List.of("u-2"));
        verify(users, times(1)).findById("u-1");
    }

    @Test
    void preloadUsers_inactiveOrUnknownPerson_staysRefused() {
        // setup
        User disabled = user("u-1", TENANT, UserRole.ADMIN);
        disabled.setStatus(UserStatus.DELETED);
        List<String> ids = List.of("u-1", "u-2");
        when(users.findByTenantIdAndIdIn(TENANT, ids)).thenReturn(List.of(disabled));
        when(users.findById("u-1")).thenReturn(Optional.of(disabled));
        when(users.findById("u-2")).thenReturn(Optional.empty());

        // execution
        resolver.preloadUsers(PrincipalType.MINGO, TENANT, ids);

        // verifications
        assertThatThrownBy(() -> resolver.resolveUser(PrincipalType.MINGO, TENANT, "u-1"))
                .isInstanceOf(AccessRefusedException.class).hasMessageContaining("not active");
        assertThatThrownBy(() -> resolver.resolveUser(PrincipalType.MINGO, TENANT, "u-2"))
                .isInstanceOf(UnknownUserException.class);
    }

    @Test
    void preloadUsers_anEvictionDuringTheRead_keepsWhatItReadOutOfTheCache() {
        // setup
        when(users.findByTenantIdAndIdIn(TENANT, List.of("u-1"))).thenAnswer(read -> {
            resolver.evictUser(TENANT, "u-1");
            return List.of(user("u-1", TENANT, UserRole.OWNER));
        });
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));

        // execution
        resolver.preloadUsers(PrincipalType.MINGO, TENANT, List.of("u-1"));

        // verifications
        assertThat(resolver.resolveUser(PrincipalType.MINGO, TENANT, "u-1").roleId()).isEqualTo("ADMIN");
    }

    @Test
    void preloadUsers_aPersonCachedMeanwhile_keepsThatEntry() {
        // setup
        when(users.findById("u-1")).thenReturn(Optional.of(user("u-1", TENANT, UserRole.ADMIN)));
        when(users.findByTenantIdAndIdIn(TENANT, List.of("u-1"))).thenAnswer(read -> {
            resolver.resolveUser(PrincipalType.MINGO, TENANT, "u-1");
            return List.of(user("u-1", TENANT, UserRole.OWNER));
        });

        // execution
        resolver.preloadUsers(PrincipalType.MINGO, TENANT, List.of("u-1"));

        // verifications
        assertThat(resolver.resolveUser(PrincipalType.MINGO, TENANT, "u-1").roleId()).isEqualTo("ADMIN");
    }

    @Test
    void preloadUsers_aDatastoreError_isAnOutage() {
        // setup
        List<String> ids = List.of("u-1");
        when(users.findByTenantIdAndIdIn(TENANT, ids)).thenThrow(new DataAccessResourceFailureException("mongo down"));

        // execution & verifications
        assertThatThrownBy(() -> resolver.preloadUsers(PrincipalType.MINGO, TENANT, ids))
                .isInstanceOf(AccessLookupException.class)
                .hasMessageContaining("Access lookup failed")
                .hasCauseInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void preloadUsers_nobody_readsNothing() {
        // execution
        resolver.preloadUsers(PrincipalType.MINGO, TENANT, List.of());

        // verifications
        verifyNoInteractions(users);
    }

    private static void advance(AtomicLong nanos, MutableClock clock, Duration by) {
        nanos.addAndGet(by.toNanos());
        clock.advance(by);
    }

    /** A wall clock the test moves together with the cache's ticker. */
    private static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static User user(String id, String tenantId, UserRole role) {
        return User.builder().id(id).tenantId(tenantId).status(UserStatus.ACTIVE)
                .roles(new ArrayList<>(List.of(role))).build();
    }

    private static User assigned(String id, String roleId) {
        User user = user(id, TENANT, UserRole.ADMIN);
        user.setAccess(AccessAssignment.builder().roleId(roleId).build());
        return user;
    }

    private static ApiKey key(String keyId, String tenantId, String userId) {
        ApiKey key = ApiKey.builder().keyId(keyId).tenantId(tenantId).userId(userId).build();
        key.setEnabled(true);
        return key;
    }

}
