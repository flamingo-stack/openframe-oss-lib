package com.openframe.api.service;

import java.time.temporal.ChronoUnit;
import com.openframe.api.dto.ApiKeyCustomers;
import com.openframe.api.dto.ApiKeyResponse;
import com.openframe.api.dto.CreateApiKeyRequest;
import com.openframe.api.dto.CreateApiKeyResponse;
import com.openframe.api.dto.UpdateApiKeyRequest;
import com.openframe.api.service.access.MemberAssignment;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.apikey.ApiKeyDisabledReason;
import com.openframe.data.exception.ApiKeyNotFoundException;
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
    private final ApiKeyStatsMongoRepository apiKeyStatsRepository = mock(ApiKeyStatsMongoRepository.class);
    private final ApiKeyService service = new ApiKeyService(apiKeyRepository, apiKeyStatsRepository,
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

            assertThat(refused).isInstanceOf(ValidationException.class).hasMessageContaining("expiry");
            assertThat(((BaseException) refused).getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
            verify(apiKeyRepository, never()).save(any());
        }

        @Test
        void pastOrBeyondAYear_refused() {
            assertThat(catchThrowable(() -> service.createApiKey(OWNER,
                    new CreateApiKeyRequest("ci", null, Instant.now().minusSeconds(1)))))
                    .isInstanceOf(ValidationException.class);
            assertThat(catchThrowable(() -> service.createApiKey(OWNER,
                    new CreateApiKeyRequest("ci", null, Instant.now().plus(Duration.ofDays(400))))))
                    .isInstanceOf(ValidationException.class);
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

            assertThat(catchThrowable(() -> service.regenerateApiKey(key.getKeyId(), OWNER, null)))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("expiry");
            verify(apiKeyRepository, never()).delete(any());
        }

        @Test
        void regenerate_keyPastItsExpiry_refused() {
            ApiKey key = stored(null);
            key.setEnabled(true);
            key.setExpiresAt(Instant.now().minusSeconds(60));

            assertThat(catchThrowable(() -> service.regenerateApiKey(key.getKeyId(), OWNER, null)))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("expiry");
            verify(apiKeyRepository, never()).delete(any());
        }

        @Test
        void regenerate_expiredKey_withANewExpiry_becomesANewWorkingKey() {
            ApiKey key = stored(ApiKeyDisabledReason.EXPIRED);
            key.setExpiresAt(Instant.now().minusSeconds(60));
            Instant inThirtyDays = Instant.now().plus(Duration.ofDays(30));

            CreateApiKeyResponse rotated = service.regenerateApiKey(key.getKeyId(), OWNER, inThirtyDays);

            assertThat(rotated.apiKey().isEnabled()).isTrue();
            assertThat(rotated.apiKey().getDisabledReason()).isNull();
            assertThat(rotated.apiKey().getExpiresAt()).isEqualTo(inThirtyDays);
            assertThat(rotated.apiKey().getId()).isNotEqualTo(key.getKeyId());
            verify(apiKeyRepository).delete(key);
        }

        @Test
        void regenerate_expiredKey_beyondAYear_refusedAndTheOldKeyKept() {
            ApiKey key = stored(ApiKeyDisabledReason.EXPIRED);

            assertThat(catchThrowable(() -> service.regenerateApiKey(key.getKeyId(), OWNER,
                    Instant.now().plus(Duration.ofDays(500))))).isInstanceOf(ValidationException.class);
            verify(apiKeyRepository, never()).delete(any());
        }

        @Test
        void regenerate_keyWithinAYear_keepsItsExpiry() {
            ApiKey key = stored(null);
            key.setEnabled(true);
            Instant inNinetyDays = Instant.now().plus(Duration.ofDays(90));
            key.setExpiresAt(inNinetyDays);

            assertThat(service.regenerateApiKey(key.getKeyId(), OWNER, null).apiKey().getExpiresAt()).isEqualTo(inNinetyDays);
        }

        @Test
        void expiredKey_renamedWithItsUnchangedExpiry_asTheConsoleSendsIt() {
            ApiKey key = stored(ApiKeyDisabledReason.EXPIRED);
            Instant expired = Instant.now().minus(Duration.ofDays(3));
            key.setExpiresAt(expired);

            service.updateApiKey(key.getKeyId(), OWNER, new UpdateApiKeyRequest("renamed", "ci runner", null,
                    Instant.parse(expired.toString())));

            assertThat(key.getName()).isEqualTo("renamed");
            assertThat(key.getDescription()).isEqualTo("ci runner");
            assertThat(key.getExpiresAt()).isEqualTo(expired);
            assertThat(key.isEnabled()).isFalse();
        }

        @Test
        void expiredKey_withADifferentExpiry_refused() {
            ApiKey key = stored(ApiKeyDisabledReason.EXPIRED);
            Instant expired = Instant.now().minus(Duration.ofDays(3));
            key.setExpiresAt(expired);

            assertThat(catchThrowable(() -> service.updateApiKey(key.getKeyId(), OWNER, new UpdateApiKeyRequest(
                    "renamed", null, null, Instant.now().plus(Duration.ofDays(30))))))
                    .isInstanceOf(ConflictException.class);
            assertThat(key.getName()).isEqualTo("ci");
            assertThat(key.getExpiresAt()).isEqualTo(expired);
            verify(apiKeyRepository, never()).save(any());
        }

        @Test
        void extendingBeyondAYear_refused() {
            ApiKey key = stored(null);

            assertThat(catchThrowable(() -> service.updateApiKey(key.getKeyId(), OWNER, new UpdateApiKeyRequest(
                    null, null, null, Instant.now().plus(Duration.ofDays(500))))))
                    .isInstanceOf(ValidationException.class);
        }
    }

    @Test
    void disabledBySystem_neverEnabledAgain_norRegenerated_unlessOnlyExpired() {
        Instant inThirtyDays = Instant.now().plus(Duration.ofDays(30));
        for (ApiKeyDisabledReason reason : ApiKeyDisabledReason.values()) {
            ApiKey key = stored(reason);

            assertThat(catchThrowable(() -> service.updateApiKey(key.getKeyId(), OWNER,
                    new UpdateApiKeyRequest(null, null, true, null)))).as(reason.name())
                    .isInstanceOf(ConflictException.class);
            if (reason == ApiKeyDisabledReason.EXPIRED) {
                continue;
            }
            assertThat(catchThrowable(() -> service.regenerateApiKey(key.getKeyId(), OWNER, inThirtyDays)))
                    .as(reason.name())
                    .isInstanceOf(ConflictException.class)
                    .extracting(refused -> ((BaseException) refused).getErrorCode()).isEqualTo(ErrorCode.ILLEGAL_STATE);
            assertThat(key.isEnabled()).isFalse();
        }
        verify(apiKeyRepository, never()).delete(any());
    }

    @Test
    void expiredBySystem_neverEnabledOrExtended_evenWithAFutureExpiry() {
        Instant renewed = Instant.now().plus(30, ChronoUnit.DAYS);
        for (ApiKeyDisabledReason reason : ApiKeyDisabledReason.values()) {
            ApiKey key = stored(reason);

            assertThat(catchThrowable(() -> service.updateApiKey(key.getKeyId(), OWNER,
                    new UpdateApiKeyRequest(null, null, true, renewed)))).as(reason.name())
                    .isInstanceOf(ConflictException.class);
            assertThat(catchThrowable(() -> service.updateApiKey(key.getKeyId(), OWNER,
                    new UpdateApiKeyRequest(null, null, null, renewed)))).as(reason.name())
                    .isInstanceOf(ConflictException.class);
            assertThat(key.isEnabled()).isFalse();
            assertThat(key.getExpiresAt()).isNull();
        }
        verify(apiKeyRepository, never()).save(any());
    }

    @Test
    void pastItsExpiry_notYetMarked_neverEnabledOrExtended_butStillRenamed() {
        ApiKey key = stored(null);
        key.setEnabled(true);
        Instant expired = Instant.now().minusSeconds(60);
        key.setExpiresAt(expired);

        assertThat(catchThrowable(() -> service.updateApiKey(key.getKeyId(), OWNER, new UpdateApiKeyRequest(
                null, null, true, Instant.now().plus(30, ChronoUnit.DAYS))))).isInstanceOf(ConflictException.class);
        assertThat(catchThrowable(() -> service.updateApiKey(key.getKeyId(), OWNER, new UpdateApiKeyRequest(
                null, null, null, Instant.now().plus(30, ChronoUnit.DAYS))))).isInstanceOf(ConflictException.class);
        assertThat(key.getExpiresAt()).isEqualTo(expired);

        service.updateApiKey(key.getKeyId(), OWNER, new UpdateApiKeyRequest("renamed", null, null, null));
        assertThat(key.getName()).isEqualTo("renamed");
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
        when(userAccessService.requireAssignable("TECHNICIAN", CustomerScope.allCustomers()))
                .thenReturn(new MemberAssignment("TECHNICIAN", CustomerScope.allCustomers()));

        CreateApiKeyResponse regenerated = service.regenerateApiKey(key.getKeyId(), OWNER, null);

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

    /** Only a key that no longer works can be deleted (CU-17tkuw6j3gx): an active key is disabled first. */
    @Nested
    class Delete {

        @Test
        void activeKey_refusedWithApiKeyActive_andTheKeyKept() {
            ApiKey key = stored(null);
            key.setEnabled(true);
            key.setExpiresAt(Instant.now().plus(Duration.ofDays(30)));

            Throwable refused = catchThrowable(() -> service.deleteApiKey(key.getKeyId(), OWNER));

            assertThat(refused).isInstanceOf(ConflictException.class).hasMessageContaining("disable it first");
            assertThat(((BaseException) refused).getErrorCode()).isEqualTo(ErrorCode.API_KEY_ACTIVE);
            assertThat(ErrorCode.API_KEY_ACTIVE.getHttpStatus()).isEqualTo(409);
            verify(apiKeyRepository, never()).delete(any());
            verify(apiKeyStatsRepository, never()).deleteById(any());
        }

        @Test
        void activeKeyWithoutAnExpiry_refused() {
            ApiKey key = stored(null);
            key.setEnabled(true);

            assertThat(catchThrowable(() -> service.deleteApiKey(key.getKeyId(), OWNER)))
                    .isInstanceOf(ConflictException.class);
            verify(apiKeyRepository, never()).delete(any());
        }

        @Test
        void disabledByItsOwner_deletedWithItsStatistics() {
            ApiKey key = stored(null);

            service.deleteApiKey(key.getKeyId(), OWNER);

            verify(apiKeyRepository).delete(key);
            verify(apiKeyStatsRepository).deleteById(key.getKeyId());
        }

        @Test
        void disabledBySystem_forAnyReason_deleted() {
            for (ApiKeyDisabledReason reason : ApiKeyDisabledReason.values()) {
                ApiKey key = stored(reason);

                service.deleteApiKey(key.getKeyId(), OWNER);

                verify(apiKeyRepository).delete(key);
            }
        }

        @Test
        void pastItsExpiry_notYetMarked_deleted() {
            ApiKey key = stored(null);
            key.setEnabled(true);
            key.setExpiresAt(Instant.now().minusSeconds(60));

            service.deleteApiKey(key.getKeyId(), OWNER);

            verify(apiKeyRepository).delete(key);
            verify(apiKeyStatsRepository).deleteById(key.getKeyId());
        }

        @Test
        void someoneElsesKey_notFound_andNothingDeleted() {
            stored(null);
            when(apiKeyRepository.findByIdAndUserIdOrElseThrow("ak_1", "u2"))
                    .thenThrow(new ApiKeyNotFoundException("ak_1", "u2"));

            assertThat(catchThrowable(() -> service.deleteApiKey("ak_1", "u2")))
                    .isInstanceOf(ApiKeyNotFoundException.class);
            verify(apiKeyRepository, never()).delete(any());
        }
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
