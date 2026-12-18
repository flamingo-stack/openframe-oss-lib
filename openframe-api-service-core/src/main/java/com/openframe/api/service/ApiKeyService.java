package com.openframe.api.service;

import com.openframe.data.exception.ApiKeyNotFoundException;
import com.openframe.access.AccessMapper;
import com.openframe.api.dto.ApiKeyCustomers;
import com.openframe.api.dto.ApiKeyResponse;
import com.openframe.api.dto.CreateApiKeyRequest;
import com.openframe.api.dto.CreateApiKeyResponse;
import com.openframe.api.dto.UpdateApiKeyRequest;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.core.exception.ApiKeyException;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.apikey.ApiKeyDisabledReason;
import com.openframe.data.document.apikey.ApiKeyStats;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.apikey.ApiKeyStatsMongoRepository;
import com.openframe.security.access.CustomerScope;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class ApiKeyService {

    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyStatsMongoRepository apiKeyStatsMongoRepository;
    private final PasswordEncoder passwordEncoder;
    private final RolesFeature rolesFeature;
    private final UserAccessService userAccessService;
    private final SecureRandom secureRandom = new SecureRandom();

    /** The longest a key may live once roles are on: a year, with a day's slack for time zones. */
    static final Duration MAX_LIFETIME = Duration.ofDays(366);

    private static final String KEY_ID_PREFIX = "ak_";
    private static final String SECRET_PREFIX = "sk_";
    private static final int KEY_ID_LENGTH = 16;
    private static final int SECRET_LENGTH = 32;

    /**
     * Create a new API key for a user
     */
    public CreateApiKeyResponse createApiKey(String userId, CreateApiKeyRequest request) {
        log.info("Creating API key '{}' for user: {}", request.name(), userId);
        Instant expiresAt = requireExpiry(request.expiresAt(), true);
        AccessAssignment access = accessOf(request.roleId(), request.customers());

        try {
            return buildAndSaveApiKey(userId, request.name(), request.description(), expiresAt, access);
        } catch (Exception e) {
            log.error("Failed to create API key for user: {}", userId, e);
            throw new ApiKeyException("Failed to create API key", e);
        }
    }

    /**
     * Get all API keys for a user
     */
    public List<ApiKeyResponse> getApiKeysForUser(String userId) {
        return apiKeyRepository.findByUserId(userId).stream()
                .map(this::mapToResponse)
                .toList();
    }

    /**
     * Get API key by ID for a specific user
     */
    public ApiKeyResponse getApiKeyById(String keyId, String userId) {
        return getApiKeyById(keyId, userId, false);
    }

    /** The key {@code keyId}: any key of the tenant with {@code everyKey} (API keys Manage), else the caller's own. */
    public ApiKeyResponse getApiKeyById(String keyId, String userId, boolean everyKey) {
        ApiKey apiKey = requireKey(keyId, userId, everyKey);
        return mapToResponse(apiKey);
    }

    /**
     * Update API key
     */
    public ApiKeyResponse updateApiKey(String keyId, String userId, UpdateApiKeyRequest request) {
        return updateApiKey(keyId, userId, request, false);
    }

    /**
     * Updates the key {@code keyId}: any key of the tenant with {@code everyKey} (API keys Manage), else the caller's
     * own. A key the system disabled as EXPIRED is enabled again by an update that also sets an expiry in the future.
     */
    public ApiKeyResponse updateApiKey(String keyId, String userId, UpdateApiKeyRequest request, boolean everyKey) {
        ApiKey apiKey = requireKey(keyId, userId, everyKey);
        Instant newExpiry = request.expiresAt() == null ? null : requireExpiry(request.expiresAt(), false);

        if (request.name() != null) {
            apiKey.setName(request.name());
        }
        if (request.description() != null) {
            apiKey.setDescription(request.description());
        }
        if (Boolean.TRUE.equals(request.enabled())) {
            if (renewsExpired(apiKey, newExpiry)) {
                apiKey.setDisabledReason(null);
            }
            requireNotDisabledBySystem(apiKey);
        }
        if (request.enabled() != null) {
            apiKey.setEnabled(request.enabled());
        }
        if (newExpiry != null) {
            apiKey.setExpiresAt(newExpiry);
        }

        touch(apiKey, userId);

        return mapToResponse(apiKeyRepository.save(apiKey));
    }

    /**
     * Delete API key and its statistics
     */
    public void deleteApiKey(String keyId, String userId) {
        deleteApiKey(keyId, userId, false);
    }

    /** Deletes the key {@code keyId}: any key of the tenant with {@code everyKey}, else the caller's own. */
    public void deleteApiKey(String keyId, String userId, boolean everyKey) {
        ApiKey apiKey = requireKey(keyId, userId, everyKey);

        apiKeyRepository.delete(apiKey);
        apiKeyStatsMongoRepository.deleteById(keyId);

        log.info("Deleted API key and its statistics: {}", keyId);
    }

    /**
     * Disable expired API keys TODO (scheduled task)
     */
    public void disableExpiredKeys() {
        List<ApiKey> expiredKeys = apiKeyRepository.findExpiredKeys(Instant.now());

        for (ApiKey key : expiredKeys) {
            key.setEnabled(false);
            key.setDisabledReason(ApiKeyDisabledReason.EXPIRED);
            key.setUpdatedAt(Instant.now());
            apiKeyRepository.save(key);
            log.info("Disabled expired API key: {}", key.getKeyId());
        }
    }


    /**
     * The key's own role and customers, when the owner may give them (the grant rules ran on the operation);
     * null follows the owner.
     */
    private AccessAssignment accessOf(String roleId, ApiKeyCustomers customers) {
        if (!StringUtils.hasText(roleId)) {
            return null;
        }
        return userAccessService.requireAssignable(roleId, scopeOf(customers)).toAssignment();
    }

    /** The customers a request names; null or all is every customer. */
    public static CustomerScope scopeOf(ApiKeyCustomers customers) {
        boolean everyCustomer = customers == null || customers.all();
        if (everyCustomer) {
            return CustomerScope.allCustomers();
        }
        return CustomerScope.of(customers.organizationIds() == null
                ? Set.of()
                : Set.copyOf(customers.organizationIds()));
    }

    /**
     * With roles on, a key lives at most a year and a new key must say when it ends; with them off, any expiry
     * or none, as before.
     *
     * @throws IllegalArgumentException for a missing, past or too distant expiry
     */
    private Instant requireExpiry(Instant expiresAt, boolean creating) {
        if (!rolesFeature.isEnabled()) {
            return expiresAt;
        }
        if (expiresAt == null) {
            if (creating) {
                throw new IllegalArgumentException("An API key needs an expiry: 30, 90 or 180 days, or a year");
            }
            return null;
        }
        Instant now = Instant.now();
        if (!expiresAt.isAfter(now)) {
            throw new IllegalArgumentException("An API key's expiry must be in the future");
        }
        if (expiresAt.isAfter(now.plus(MAX_LIFETIME))) {
            throw new IllegalArgumentException("An API key lives at most a year");
        }
        return expiresAt;
    }

    /**
     * The key the caller works on: with {@code everyKey} (API keys Manage, which covers every key of the tenant) any
     * key of this tenant, else only one {@code userId} owns. Not found either way for a key outside that.
     */
    private ApiKey requireKey(String keyId, String userId, boolean everyKey) {
        if (!everyKey) {
            return apiKeyRepository.findByIdAndUserIdOrElseThrow(keyId, userId);
        }
        return apiKeyRepository.findByKeyId(keyId).orElseThrow(() -> new ApiKeyNotFoundException(keyId));
    }

    /**
     * Whether an update enables again a key the system disabled only because it expired, while setting a new expiry
     * in the future: the expiry was the only reason, and it no longer holds.
     */
    private static boolean renewsExpired(ApiKey apiKey, Instant newExpiry) {
        return apiKey.getDisabledReason() == ApiKeyDisabledReason.EXPIRED && newExpiry != null
                && newExpiry.isAfter(Instant.now());
    }

    /** A key the system disabled is never enabled or regenerated: the owner creates a new one (decision 14). */
    private static void requireNotDisabledBySystem(ApiKey apiKey) {
        if (apiKey.getDisabledReason() != null) {
            throw new IllegalStateException("This key was disabled (" + apiKey.getDisabledReason()
                    + ") and cannot be enabled again; create a new key");
        }
    }

    /** Why the key does not work without anyone disabling it by hand; EXPIRED for one past its expiry. */
    private static ApiKeyDisabledReason disabledReasonOf(ApiKey apiKey) {
        if (apiKey.getDisabledReason() != null) {
            return apiKey.getDisabledReason();
        }
        return apiKey.isExpired() ? ApiKeyDisabledReason.EXPIRED : null;
    }

    private static ApiKeyCustomers customersOf(AccessAssignment access) {
        if (access == null) {
            return null;
        }
        CustomerScope scope = AccessMapper.scopeOf(access.getScope());
        return scope.all()
                ? ApiKeyCustomers.allCustomers()
                : new ApiKeyCustomers(false, List.copyOf(scope.organizationIds()));
    }

    private void touch(ApiKey apiKey, String actor) {
        apiKey.setUpdatedAt(Instant.now());
        apiKey.setUpdatedBy(actor);
    }

    private String generateKeyId() {
        byte[] bytes = new byte[KEY_ID_LENGTH / 2];
        secureRandom.nextBytes(bytes);
        return KEY_ID_PREFIX + bytesToHex(bytes);
    }

    private String generateSecret() {
        byte[] bytes = new byte[SECRET_LENGTH / 2];
        secureRandom.nextBytes(bytes);
        return bytesToHex(bytes);
    }

    private String bytesToHex(byte[] bytes) {
        StringBuilder result = new StringBuilder();
        for (byte b : bytes) {
            result.append(String.format("%02x", b));
        }
        return result.toString();
    }

    private ApiKeyResponse mapToResponse(ApiKey apiKey) {
        log.debug("Getting stats for API key: {}", apiKey.getKeyId());
        ApiKeyStats totalStats = apiKeyStatsMongoRepository.findById(apiKey.getKeyId()).orElse(null);

        if (totalStats != null) {
            log.debug("Found stats for {}: total={}, successful={}, failed={}",
                    apiKey.getKeyId(), totalStats.getTotalRequests(),
                    totalStats.getSuccessfulRequests(), totalStats.getFailedRequests());
        } else {
            log.debug("No stats found for API key: {}", apiKey.getKeyId());
        }

        return ApiKeyResponse.builder()
                .id(apiKey.getKeyId())
                .name(apiKey.getName())
                .description(apiKey.getDescription())
                .enabled(apiKey.isEnabled())
                .createdAt(apiKey.getCreatedAt())
                .updatedAt(apiKey.getUpdatedAt())
                .createdBy(apiKey.getCreatedBy())
                .updatedBy(apiKey.getUpdatedBy())
                .expiresAt(apiKey.getExpiresAt())
                .lastUsed(totalStats != null && totalStats.getLastUsed() != null ?
                        totalStats.getLastUsed().toInstant(ZoneOffset.UTC) : null)
                .totalRequests(totalStats != null ? totalStats.getTotalRequests() : 0L)
                .successfulRequests(totalStats != null ? totalStats.getSuccessfulRequests() : 0L)
                .failedRequests(totalStats != null ? totalStats.getFailedRequests() : 0L)
                .roleId(apiKey.getAccess() == null ? null : apiKey.getAccess().getRoleId())
                .customers(customersOf(apiKey.getAccess()))
                .disabledReason(disabledReasonOf(apiKey))
                .build();
    }

    /**
     * Regenerate API key (creates new key with same metadata but new secret)
     */
    public CreateApiKeyResponse regenerateApiKey(String keyId, String userId) {
        return regenerateApiKey(keyId, userId, false);
    }

    /**
     * Rotates the key {@code keyId}: any key of the tenant with {@code everyKey}, else the caller's own. The new key
     * keeps the old one's owner; the caller is recorded as the one who made it.
     */
    public CreateApiKeyResponse regenerateApiKey(String keyId, String userId, boolean everyKey) {
        log.info("Regenerating API key {} for user: {}", keyId, userId);

        ApiKey existingKey = requireKey(keyId, userId, everyKey);
        requireNotDisabledBySystem(existingKey);

        String name = existingKey.getName();
        String description = existingKey.getDescription();
        // The new key gets the expiry rules too, checked before the old key goes: rotation never makes a key
        // without an expiry, or one beyond a year, once roles are on.
        Instant expiresAt = requireExpiry(existingKey.getExpiresAt(), true);

        apiKeyRepository.delete(existingKey);
        log.debug("Deleted old API key: {}", keyId);

        return buildAndSaveApiKey(existingKey.getUserId(), userId, name, description, expiresAt,
                existingKey.getAccess());
    }

    /**
     * Build and save API key with generated credentials
     */
    private CreateApiKeyResponse buildAndSaveApiKey(String userId, String name, String description, Instant expiresAt,
                                                    AccessAssignment access) {
        return buildAndSaveApiKey(userId, userId, name, description, expiresAt, access);
    }

    /** Builds and saves a key owned by {@code ownerId}, made by {@code actorId}. */
    private CreateApiKeyResponse buildAndSaveApiKey(String ownerId, String actorId, String name, String description,
                                                    Instant expiresAt, AccessAssignment access) {
        String keyId = generateKeyId();
        String secret = generateSecret();
        String hashedSecret = passwordEncoder.encode(secret);

        log.debug("Generated keyId: {}", keyId);
        log.debug("Generated secret length: {}", secret.length());

        Instant now = Instant.now();
        ApiKey apiKey = ApiKey.builder()
                .keyId(keyId)
                .hashedKey(hashedSecret)
                .name(name)
                .description(description)
                .userId(ownerId)
                .enabled(true)
                .expiresAt(expiresAt)
                .access(access)
                .createdAt(now)
                .updatedAt(now)
                .createdBy(actorId)
                .updatedBy(actorId)
                .build();

        log.debug("Built API key with keyId: {}", apiKey.getKeyId());

        ApiKey savedKey = apiKeyRepository.save(apiKey);
        log.info("Saved API key with ID: {}", savedKey.getKeyId());

        return new CreateApiKeyResponse(
                mapToResponse(savedKey),
                keyId + "." + SECRET_PREFIX + secret
        );
    }
} 