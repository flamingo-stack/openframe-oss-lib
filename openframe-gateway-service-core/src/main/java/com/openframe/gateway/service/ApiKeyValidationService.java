package com.openframe.gateway.service;

import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.reactive.repository.apikey.ReactiveApiKeyRepository;
import com.openframe.data.reactive.repository.user.ReactiveUserRepository;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import static org.springframework.util.StringUtils.hasText;

/**
 * Clean, focused service for API key validation only
 * 
 * Responsibilities:
 * - Parse and validate API key format
 * - Verify API key existence and status
 * - Authenticate API key secret
 * - Verify the key's owner is still an active user
 * - Return validation results
 *
 * Statistics are handled by ApiKeyStatsDataService for better separation of concerns
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApiKeyValidationService {

    private final ReactiveApiKeyRepository apiKeyRepository;
    private final ReactiveUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final ApiKeyStatsService apiKeyStatsService;
    
    private static final String API_KEY_PREFIX = "ak_";
    private static final String SECRET_SEPARATOR = ".sk_";
    private static final String KEY_EXPIRED = "The API key has expired";
    
    /**
     * Validate API key and update statistics
     * 
     * @param fullApiKey Full API key in format: ak_{keyId}.sk_{secret}
     * @return Mono<ApiKeyValidationResult> containing validation result
     */
    public Mono<ApiKeyValidationResult> validateApiKey(String fullApiKey, String tenantId) {
        log.debug("Validating API key format and credentials");

        ParsedApiKey parsed = parseApiKey(fullApiKey);
        if (!parsed.valid()) {
            log.warn("Invalid API key format: {}", parsed.errorMessage());
            return Mono.just(ApiKeyValidationResult.invalid(parsed.errorMessage()));
        }

        return apiKeyRepository.findById(parsed.keyId())
                .flatMap(apiKey -> verify(apiKey, parsed, tenantId))
                .switchIfEmpty(Mono.defer(() -> {
                    log.warn("API key not found: {}", parsed.keyId());
                    return Mono.just(ApiKeyValidationResult.invalid("API key not found", parsed.keyId()));
                }))
                .onErrorResume(error -> {
                    log.error("Error during API key validation", error);
                    return Mono.just(ApiKeyValidationResult.invalid("Internal validation error"));
                });
    }

    private Mono<ApiKeyValidationResult> verify(ApiKey apiKey, ParsedApiKey parsed, String tenantId) {
        if (!apiKey.isActive()) {
            log.warn("API key is not active or expired: {}", parsed.keyId());
            String reason = inactiveReasonOf(apiKey);
            return Mono.just(ApiKeyValidationResult.invalid("API key is not active or expired", reason, apiKey));
        }

        if (!passwordEncoder.matches(parsed.secret(), apiKey.getHashedKey())) {
            log.warn("Invalid secret for API key: {}", parsed.keyId());
            apiKeyStatsService.incrementFailed(parsed.keyId(), tenantId);
            return Mono.just(ApiKeyValidationResult.invalid("Invalid API key secret", apiKey));
        }

        return findOwner(apiKey)
                .filter(owner -> owner.getStatus() == UserStatus.ACTIVE)
                .map(_ -> accepted(apiKey))
                .switchIfEmpty(Mono.fromSupplier(() -> ownerNotActive(apiKey)));
    }

    private static String inactiveReasonOf(ApiKey apiKey) {
        return switch (apiKey.getDisabledReason()) {
            case OWNER_REMOVED -> "The API key was disabled because its owner was removed";
            case OWNER_ACCESS_REDUCED -> "The API key was disabled because it allowed more than its owner can do";
            case EXPIRED -> KEY_EXPIRED;
            case null -> apiKey.isExpired() ? KEY_EXPIRED : "The API key is disabled";
        };
    }

    private static ApiKeyValidationResult accepted(ApiKey apiKey) {
        log.debug("API key validation successful for: {}", apiKey.getKeyId());
        return ApiKeyValidationResult.valid(apiKey);
    }

    private static ApiKeyValidationResult ownerNotActive(ApiKey apiKey) {
        log.warn("Owner {} of API key {} is missing or not active", apiKey.getUserId(), apiKey.getKeyId());
        return ApiKeyValidationResult.invalid("API key owner is not active", apiKey);
    }

    /**
     * The user who created the key. Tenant-first when the key names its tenant: the shared gateway
     * bypasses the tenant aspect, so a bare id lookup would not be scoped. A key with no owner has
     * none, and is rejected.
     */
    private Mono<User> findOwner(ApiKey apiKey) {
        String userId = apiKey.getUserId();
        if (!hasText(userId)) {
            return Mono.empty();
        }
        return hasText(apiKey.getTenantId())
                ? userRepository.findByTenantIdAndId(apiKey.getTenantId(), userId)
                : userRepository.findById(userId);
    }

    /**
     * Record successful request and update last used timestamp
     * 
     * @param keyId API key identifier
     */
    public void recordSuccessfulRequest(String keyId, String tenantId) {
        log.debug("Recording successful request for API key: {}", keyId);

        apiKeyStatsService.incrementSuccessful(keyId, tenantId);
    }

    /**
     * Record failed request
     *
     * @param keyId API key identifier
     */
    public void recordFailedRequest(String keyId, String tenantId) {
        log.debug("Recording failed request for API key: {}", keyId);

        apiKeyStatsService.incrementFailed(keyId, tenantId);
    }
    
    /**
     * Parse API key format: ak_{keyId}.sk_{secret}
     * 
     * @param fullApiKey Full API key string
     * @return ParsedApiKey containing keyId, secret, and validation status
     */
    private ParsedApiKey parseApiKey(String fullApiKey) {
        if (fullApiKey == null || fullApiKey.trim().isEmpty()) {
            return ParsedApiKey.invalid("API key is required");
        }

        if (!fullApiKey.contains(SECRET_SEPARATOR)) {
            return ParsedApiKey.invalid("Invalid API key format - missing secret separator");
        }

        String[] parts = fullApiKey.split("\\" + SECRET_SEPARATOR);
        if (parts.length != 2) {
            return ParsedApiKey.invalid("Invalid API key format - incorrect structure");
        }
        
        String keyId = parts[0];
        String secret = parts[1];

        if (!keyId.startsWith(API_KEY_PREFIX)) {
            return ParsedApiKey.invalid("Invalid API key format - incorrect prefix");
        }

        if (keyId.length() < API_KEY_PREFIX.length() + 8) {
            return ParsedApiKey.invalid("Invalid API key format - keyId too short");
        }

        if (secret.length() < 16) {
            return ParsedApiKey.invalid("Invalid API key format - secret too short");
        }
        
        return ParsedApiKey.valid(keyId, secret);
    }

    /**
     * Internal class for parsed API key components
     */
    private record ParsedApiKey(boolean valid, String errorMessage, String keyId, String secret) {

        public static ParsedApiKey valid(String keyId, String secret) {
            return new ParsedApiKey(true, null, keyId, secret);
        }

        public static ParsedApiKey invalid(String errorMessage) {
            return new ParsedApiKey(false, errorMessage, null, null);
        }
    }
    
    /**
     * Result of API key validation
     */
    @Getter
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public static class ApiKeyValidationResult {
        private final boolean valid;
        private final String errorMessage;
        private final String refusalReason;
        private final String keyId;
        private final ApiKey apiKey;
        
        public static ApiKeyValidationResult valid(ApiKey apiKey) {
            return new ApiKeyValidationResult(true, null, null, apiKey.getKeyId(), apiKey);
        }
        
        public static ApiKeyValidationResult invalid(String errorMessage) {
            return new ApiKeyValidationResult(false, errorMessage, errorMessage, null, null);
        }

        public static ApiKeyValidationResult invalid(String errorMessage, String keyId) {
            return new ApiKeyValidationResult(false, errorMessage, errorMessage, keyId, null);
        }

        public static ApiKeyValidationResult invalid(String errorMessage, ApiKey apiKey) {
            return new ApiKeyValidationResult(false, errorMessage, errorMessage, apiKey.getKeyId(), apiKey);
        }

        public static ApiKeyValidationResult invalid(String errorMessage, String refusalReason, ApiKey apiKey) {
            return new ApiKeyValidationResult(false, errorMessage, refusalReason, apiKey.getKeyId(), apiKey);
        }
    }
} 