package com.openframe.api.service;

import java.time.temporal.ChronoUnit;
import com.openframe.data.exception.ApiKeyNotFoundException;
import com.openframe.api.dto.ApiKeyCustomers;
import com.openframe.api.dto.ApiKeyResponse;
import com.openframe.api.dto.CreateApiKeyRequest;
import com.openframe.api.dto.CreateApiKeyResponse;
import com.openframe.api.dto.UpdateApiKeyRequest;
import com.openframe.api.service.access.MemberAssignment;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.apikey.ApiKeyDisabledReason;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.apikey.ApiKeyStatsMongoRepository;
import com.openframe.security.access.CustomerScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.NoOpPasswordEncoder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An API key as an RBAC principal (CU-17tkuw6ebp7): its own role and customers, a required expiry once roles
 * are on, and a key the system disabled never enabled again. With roles off nothing changes.
 */
class ApiKeyLifecycleTest {

    private static final String OWNER = "u1";

    private final ApiKeyRepository apiKeyRepository = mock(ApiKeyRepository.class);
    private final RolesFeature rolesFeature = mock(RolesFeature.class);
    private final UserAccessService userAccessService = mock(UserAccessService.class);
    private final ApiKeyService service = new ApiKeyService(apiKeyRepository, mock(ApiKeyStatsMongoRepository.class),
            NoOpPasswordEncoder.getInstance(), rolesFeature, userAccessService);

    @BeforeEach
    void setUp() {
        when(apiKeyRepository.save(any(ApiKey.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Nested
    class RolesOff {

        @Test
        void noExpiry_stillAllowed_andTheKeyFollowsItsOwner() {
            CreateApiKeyResponse created = service.createApiKey(OWNER, new CreateApiKeyRequest("ci", null, null));

            assertThat(created.apiKey().getExpiresAt()).isNull();
            assertThat(created.apiKey().getRoleId()).isNull();
            assertThat(created.apiKey().getCustomers()).isNull();
            assertThat(savedKey().getAccess()).isNull();
        }

        @Test
        void anyExpiry_storedAsSent() {
            Instant inTwoYears = Instant.now().plus(Duration.ofDays(730));

            service.createApiKey(OWNER, new CreateApiKeyRequest("ci", null, inTwoYears));

            assertThat(savedKey().getExpiresAt()).isEqualTo(inTwoYears);
        }
    }

    @Nested
    class RolesOn {

        @BeforeEach
        void rolesOn() {
            when(rolesFeature.isEnabled()).thenReturn(true);
        }

        @Test
        void noExpiry_refused() {
            Throwable refused = catchThrowable(() -> service.createApiKey(OWNER, new CreateApiKeyRequest("ci", null, null)));

            assertThat(refused).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("expiry");
            verify(apiKeyRepository, never()).save(any());
        }

        @Test
        void pastOrBeyondAYear_refused() {
            assertThat(catchThrowable(() -> service.createApiKey(OWNER,
                    new CreateApiKeyRequest("ci", null, Instant.now().minusSeconds(1)))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(catchThrowable(() -> service.createApiKey(OWNER,
                    new CreateApiKeyRequest("ci", null, Instant.now().plus(Duration.ofDays(400))))))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void aYear_allowed() {
            Instant inAYear = Instant.now().plus(Duration.ofDays(365));

            assertThat(service.createApiKey(OWNER, new CreateApiKeyRequest("ci", null, inAYear)).apiKey().getExpiresAt())
                    .isEqualTo(inAYear);
        }

        @Test
        void ownRoleAndCustomers_checkedAndStored() {
            CustomerScope one = CustomerScope.of(Set.of("org-1"));
            when(userAccessService.requireAssignable("READ_ONLY", one))
                    .thenReturn(new MemberAssignment("READ_ONLY", one));

            CreateApiKeyResponse created = service.createApiKey(OWNER, CreateApiKeyRequest.builder().name("ci")
                    .expiresAt(Instant.now().plus(Duration.ofDays(90))).roleId("READ_ONLY")
                    .customers(new ApiKeyCustomers(false, List.of("org-1"))).build());

            assertThat(savedKey().getAccess().getRoleId()).isEqualTo("READ_ONLY");
            assertThat(created.apiKey().getRoleId()).isEqualTo("READ_ONLY");
            assertThat(created.apiKey().getCustomers()).isEqualTo(new ApiKeyCustomers(false, List.of("org-1")));
            assertThat(created.fullKey()).startsWith("ak_").contains(".sk_");
        }

        @Test
        void regenerate_keyWithoutAnExpiry_refusedAndTheOldKeyKept() {
            ApiKey key = stored(null);
            key.setEnabled(true);

            assertThat(catchThrowable(() -> service.regenerateApiKey(key.getKeyId(), OWNER)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("expiry");
            verify(apiKeyRepository, never()).delete(any());
        }

        @Test
        void regenerate_keyPastItsExpiry_refused() {
            ApiKey key = stored(null);
            key.setEnabled(true);
            key.setExpiresAt(Instant.now().minusSeconds(60));

            assertThat(catchThrowable(() -> service.regenerateApiKey(key.getKeyId(), OWNER)))
                    .isInstanceOf(IllegalArgumentException.class);
            verify(apiKeyRepository, never()).delete(any());
        }

        @Test
        void regenerate_keyWithinAYear_keepsItsExpiry() {
            ApiKey key = stored(null);
            key.setEnabled(true);
            Instant inNinetyDays = Instant.now().plus(Duration.ofDays(90));
            key.setExpiresAt(inNinetyDays);

            assertThat(service.regenerateApiKey(key.getKeyId(), OWNER).apiKey().getExpiresAt()).isEqualTo(inNinetyDays);
        }

        @Test
        void extendingBeyondAYear_refused() {
            ApiKey key = stored(null);

            assertThat(catchThrowable(() -> service.updateApiKey(key.getKeyId(), OWNER, new UpdateApiKeyRequest(
                    null, null, null, Instant.now().plus(Duration.ofDays(500))))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void disabledBySystem_neverEnabledAgain_norRegenerated() {
        for (ApiKeyDisabledReason reason : ApiKeyDisabledReason.values()) {
            ApiKey key = stored(reason);

            assertThat(catchThrowable(() -> service.updateApiKey(key.getKeyId(), OWNER,
                    new UpdateApiKeyRequest(null, null, true, null)))).as(reason.name())
                    .isInstanceOf(IllegalStateException.class);
            assertThat(catchThrowable(() -> service.regenerateApiKey(key.getKeyId(), OWNER))).as(reason.name())
                    .isInstanceOf(IllegalStateException.class);
            assertThat(key.isEnabled()).isFalse();
        }
        verify(apiKeyRepository, never()).delete(any());
    }

    @Test
    void expiredBySystem_enabledAgain_byTheUpdateThatSetsAFutureExpiry() {
        when(rolesFeature.isEnabled()).thenReturn(true);
        ApiKey key = stored(ApiKeyDisabledReason.EXPIRED);
        Instant renewed = Instant.now().plus(30, ChronoUnit.DAYS);

        ApiKeyResponse updated = service.updateApiKey(key.getKeyId(), OWNER,
                new UpdateApiKeyRequest(null, null, true, renewed));

        assertThat(updated.isEnabled()).isTrue();
        assertThat(updated.getDisabledReason()).isNull();
        assertThat(key.getExpiresAt()).isEqualTo(renewed);
    }

    @Test
    void expiredBySystem_enablingWithoutANewExpiry_stillRefused_otherReasonsEvenWithOne() {
        ApiKey expired = stored(ApiKeyDisabledReason.EXPIRED);

        assertThat(catchThrowable(() -> service.updateApiKey(expired.getKeyId(), OWNER,
                new UpdateApiKeyRequest(null, null, true, null)))).isInstanceOf(IllegalStateException.class);
        ApiKey removed = stored(ApiKeyDisabledReason.OWNER_REMOVED);
        assertThat(catchThrowable(() -> service.updateApiKey(removed.getKeyId(), OWNER,
                new UpdateApiKeyRequest(null, null, true, Instant.now().plus(30, ChronoUnit.DAYS)))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(removed.isEnabled()).isFalse();
    }

    @Test
    void manageOverEveryKey_reachesAnotherPersonsKey_andARotationKeepsItsOwner() {
        ApiKey theirs = ApiKey.builder().keyId("ak_2").userId("u2").name("ci").enabled(true).build();
        when(apiKeyRepository.findByKeyId("ak_2")).thenReturn(Optional.of(theirs));
        when(apiKeyRepository.findByIdAndUserIdOrElseThrow("ak_2", "admin"))
                .thenThrow(new ApiKeyNotFoundException("ak_2", "admin"));

        assertThat(service.getApiKeyById("ak_2", "admin", true).getName()).isEqualTo("ci");
        assertThat(catchThrowable(() -> service.getApiKeyById("ak_2", "admin", false)))
                .isInstanceOf(ApiKeyNotFoundException.class);
        CreateApiKeyResponse rotated = service.regenerateApiKey("ak_2", "admin", true);

        ApiKey saved = savedKey();
        assertThat(saved.getUserId()).isEqualTo("u2");
        assertThat(saved.getCreatedBy()).isEqualTo("admin");
        assertThat(rotated.apiKey()).isNotNull();
        verify(apiKeyRepository).delete(theirs);
    }

    @Test
    void disabledByItsOwner_enabledAgain() {
        ApiKey key = stored(null);

        ApiKeyResponse updated = service.updateApiKey(key.getKeyId(), OWNER, new UpdateApiKeyRequest(null, null, true, null));

        assertThat(updated.isEnabled()).isTrue();
        assertThat(updated.getDisabledReason()).isNull();
    }

    @Test
    void regenerate_keepsTheKeysRole() {
        ApiKey key = stored(null);
        key.setEnabled(true);
        key.setAccess(AccessAssignment.builder().roleId("TECHNICIAN").scope(ScopeAssignment.allCustomers()).build());

        CreateApiKeyResponse regenerated = service.regenerateApiKey(key.getKeyId(), OWNER);

        assertThat(regenerated.apiKey().getRoleId()).isEqualTo("TECHNICIAN");
        assertThat(regenerated.apiKey().getCustomers()).isEqualTo(ApiKeyCustomers.allCustomers());
    }

    @Test
    void expiredKey_listedWithItsReason_andTheExpiryJobRecordsIt() {
        ApiKey key = stored(null);
        key.setEnabled(true);
        key.setExpiresAt(Instant.now().minusSeconds(60));
        when(apiKeyRepository.findByUserId(OWNER)).thenReturn(List.of(key));
        when(apiKeyRepository.findExpiredKeys(any())).thenReturn(List.of(key));

        assertThat(service.getApiKeysForUser(OWNER)).singleElement()
                .extracting(ApiKeyResponse::getDisabledReason).isEqualTo(ApiKeyDisabledReason.EXPIRED);
        service.disableExpiredKeys();
        assertThat(key.isEnabled()).isFalse();
        assertThat(key.getDisabledReason()).isEqualTo(ApiKeyDisabledReason.EXPIRED);
    }

    private ApiKey stored(ApiKeyDisabledReason reason) {
        ApiKey key = ApiKey.builder().keyId("ak_1").userId(OWNER).name("ci").enabled(false).disabledReason(reason)
                .build();
        when(apiKeyRepository.findByIdAndUserIdOrElseThrow("ak_1", OWNER)).thenReturn(key);
        when(apiKeyRepository.findByIdAndUserId("ak_1", OWNER)).thenReturn(Optional.of(key));
        return key;
    }

    private ApiKey savedKey() {
        ArgumentCaptor<ApiKey> saved = ArgumentCaptor.forClass(ApiKey.class);
        verify(apiKeyRepository).save(saved.capture());
        return saved.getValue();
    }
}
