package com.openframe.gateway.service;

import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.apikey.ApiKeyDisabledReason;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.reactive.repository.apikey.ReactiveApiKeyRepository;
import com.openframe.data.reactive.repository.user.ReactiveUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import reactor.core.publisher.Mono;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ApiKeyValidationServiceTest {

    private static final String KEY_ID = "ak_12345678abc";
    private static final String SECRET = "0123456789abcdefSECRET";
    private static final String FULL_KEY = KEY_ID + ".sk_" + SECRET;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final ReactiveApiKeyRepository repository = mock(ReactiveApiKeyRepository.class);
    private final ReactiveUserRepository users = mock(ReactiveUserRepository.class);
    private final ApiKeyStatsService stats = mock(ApiKeyStatsService.class);
    private ApiKeyValidationService service;

    @BeforeEach
    void setUp() {
        service = new ApiKeyValidationService(repository, users, encoder, stats);
        ownerIs(UserStatus.ACTIVE);
    }

    private ApiKey key(boolean enabled, Instant expiresAt) {
        return ApiKey.builder().keyId(KEY_ID).userId("user-1").tenantId("t").hashedKey(encoder.encode(SECRET))
                .enabled(enabled).expiresAt(expiresAt).build();
    }

    private void ownerIs(UserStatus status) {
        when(users.findByTenantIdAndId("t", "user-1"))
                .thenReturn(Mono.just(User.builder().id("user-1").tenantId("t").status(status).build()));
    }

    private ApiKeyValidationService.ApiKeyValidationResult validate(String fullKey) {
        return service.validateApiKey(fullKey, "t").block();
    }

    @Test
    void shouldAcceptActiveKeyWithMatchingSecret() {
        ApiKey stored = key(true, Instant.now().plusSeconds(3600));
        when(repository.findById(KEY_ID)).thenReturn(Mono.just(stored));

        ApiKeyValidationService.ApiKeyValidationResult result = validate(FULL_KEY);

        assertThat(result.isValid()).isTrue();
        assertThat(result.getApiKey()).isSameAs(stored);
        verify(stats, never()).incrementFailed(anyString(), anyString());
    }

    @Test
    void shouldRejectWrongSecretAndCountFailure() {
        ApiKey stored = key(true, null);
        when(repository.findById(KEY_ID)).thenReturn(Mono.just(stored));

        ApiKeyValidationService.ApiKeyValidationResult result = validate(KEY_ID + ".sk_wrong-secret-0000000");

        assertThat(result.isValid()).isFalse();
        assertThat(result.getApiKey()).isSameAs(stored);
        assertThat(result.getRefusalReason()).isEqualTo("Invalid API key secret");
        assertThat(result.getErrorMessage()).isEqualTo("Invalid API key secret");
        verify(stats).incrementFailed(KEY_ID, "t");
    }

    @Test
    void shouldRejectDisabledOrExpiredKeyEvenWithRightSecret() {
        ApiKey disabled = key(false, null);
        ApiKey expired = key(true, Instant.now().minusSeconds(1));
        when(repository.findById(KEY_ID)).thenReturn(Mono.just(disabled), Mono.just(expired));

        assertThat(validate(FULL_KEY))
                .returns("API key is not active or expired",
                        ApiKeyValidationService.ApiKeyValidationResult::getErrorMessage)
                .returns(disabled, ApiKeyValidationService.ApiKeyValidationResult::getApiKey);
        assertThat(validate(FULL_KEY))
                .returns("API key is not active or expired",
                        ApiKeyValidationService.ApiKeyValidationResult::getErrorMessage)
                .returns("The API key has expired",
                        ApiKeyValidationService.ApiKeyValidationResult::getRefusalReason)
                .returns(expired, ApiKeyValidationService.ApiKeyValidationResult::getApiKey);
    }

    @ParameterizedTest
    @CsvSource({
            "OWNER_REMOVED       , The API key was disabled because its owner was removed",
            "OWNER_ACCESS_REDUCED, The API key was disabled because it allowed more than its owner can do",
            "EXPIRED             , The API key has expired",
            "                    , The API key is disabled"
    })
    void validateApiKey_disabledKey_saysWhyItWasDisabled(ApiKeyDisabledReason disabledReason, String refusalReason) {
        // setup
        ApiKey disabled = key(false, null);
        disabled.setDisabledReason(disabledReason);
        when(repository.findById(KEY_ID)).thenReturn(Mono.just(disabled));

        // execution
        ApiKeyValidationService.ApiKeyValidationResult result = validate(FULL_KEY);

        // verifications
        assertThat(result.getRefusalReason()).isEqualTo(refusalReason);
    }

    @Test
    void shouldRejectUnknownKey() {
        when(repository.findById(KEY_ID)).thenReturn(Mono.empty());

        assertThat(validate(FULL_KEY))
                .returns("API key not found", ApiKeyValidationService.ApiKeyValidationResult::getErrorMessage)
                .returns(KEY_ID, ApiKeyValidationService.ApiKeyValidationResult::getKeyId);
    }

    @Test
    void shouldReportRepositoryErrorWithoutDetails() {
        when(repository.findById(KEY_ID)).thenReturn(Mono.error(new IllegalStateException("mongo down: host=10.0.0.3")));

        ApiKeyValidationService.ApiKeyValidationResult result = validate(FULL_KEY);

        assertThat(result.isValid()).isFalse();
        assertThat(result.getErrorMessage()).isEqualTo("Internal validation error");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "ak_12345678abc", "ak_12345678abc.sk_short", "xx_12345678abc.sk_0123456789abcdef",
            "ak_123.sk_0123456789abcdef", "ak_12345678abc.sk_0123456789abcdef.sk_0123456789abcdef"})
    void shouldRejectMalformedKeysWithoutTouchingTheDatabase(String fullKey) {
        assertThat(validate(fullKey).isValid()).isFalse();
        verifyNoInteractions(repository);
    }

    @Test
    void shouldDelegateCountersToStats() {
        service.recordSuccessfulRequest(KEY_ID, "t");
        service.recordFailedRequest(KEY_ID, "t");

        verify(stats).incrementSuccessful(KEY_ID, "t");
        verify(stats).incrementFailed(KEY_ID, "t");
    }

    @Test
    void shouldRejectKeyOfInactiveOwner() {
        ApiKey stored = key(true, null);
        when(repository.findById(KEY_ID)).thenReturn(Mono.just(stored));
        ownerIs(UserStatus.DELETED);

        ApiKeyValidationService.ApiKeyValidationResult result = validate(FULL_KEY);

        assertThat(result.isValid()).isFalse();
        assertThat(result.getApiKey()).isSameAs(stored);
        assertThat(result.getErrorMessage()).isEqualTo("API key owner is not active");
    }

    @Test
    void shouldRejectKeyWhoseOwnerIsGone() {
        when(repository.findById(KEY_ID)).thenReturn(Mono.just(key(true, null)));
        when(users.findByTenantIdAndId("t", "user-1")).thenReturn(Mono.empty());

        assertThat(validate(FULL_KEY).getErrorMessage()).isEqualTo("API key owner is not active");
    }

    @Test
    void shouldLookUpOwnerByIdWhenKeyHasNoTenant() {
        ApiKey stored = key(true, null);
        stored.setTenantId(null);
        when(repository.findById(KEY_ID)).thenReturn(Mono.just(stored));
        when(users.findById("user-1")).thenReturn(Mono.just(User.builder().id("user-1").status(UserStatus.ACTIVE).build()));

        assertThat(validate(FULL_KEY).isValid()).isTrue();
    }

    @Test
    void shouldRejectKeyWithoutOwner() {
        ApiKey stored = key(true, null);
        stored.setUserId(null);
        when(repository.findById(KEY_ID)).thenReturn(Mono.just(stored));

        assertThat(validate(FULL_KEY).getErrorMessage()).isEqualTo("API key owner is not active");
    }
}
