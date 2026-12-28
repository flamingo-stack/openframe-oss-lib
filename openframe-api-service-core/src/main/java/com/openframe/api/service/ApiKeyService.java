package com.openframe.api.service;

import com.openframe.access.AccessMapper;
import com.openframe.api.dto.ApiKeyCustomers;
import com.openframe.api.dto.ApiKeyResponse;
import com.openframe.api.dto.CreateApiKeyRequest;
import com.openframe.api.dto.CreateApiKeyResponse;
import com.openframe.api.dto.UpdateApiKeyRequest;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.core.exception.ApiKeyException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ValidationException;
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
        ApiKey apiKey = apiKeyRepository.findByIdAndUserIdOrElseThrow(keyId, userId);
        return mapToResponse(apiKey);
    }

    /**
     * Updates the caller's own key. A key the system disabled, an expired one included, is never enabled again and
     * never gets a new expiry: the owner creates a new key, or regenerates an expired one with a new expiry. Its name
     * and description still change: an {@code expiresAt} equal to the stored one, which the console's edit dialog
     * always sends, is no expiry change.
     */
    public ApiKeyResponse updateApiKey(String keyId, String userId, UpdateApiKeyRequest request) {
        ApiKey apiKey = apiKeyRepository.findByIdAndUserIdOrElseThrow(keyId, userId);
        boolean expiryChanged = request.expiresAt() != null && !request.expiresAt().equals(apiKey.getExpiresAt());
        Instant newExpiry = expiryChanged ? requireExpiry(request.expiresAt(), false) : null;
        if (Boolean.TRUE.equals(request.enabled()) || newExpiry != null) {
            requireNotDisabledBySystem(apiKey);
        }

        if (request.name() != null) {
            apiKey.setName(request.name());
        }
        if (request.description() != null) {
            apiKey.setDescription(request.description());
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
     * Deletes the caller's own key and its statistics. Only a key that no longer works can go: one disabled, by its
     * owner or by the system, or one past its expiry. A working key is disabled first.
     *
     * @throws ConflictException with {@link ErrorCode#API_KEY_ACTIVE} for a key that still works
     */
    public void deleteApiKey(String keyId, String userId) {
        ApiKey apiKey = apiKeyRepository.findByIdAndUserIdOrElseThrow(keyId, userId);
        if (apiKey.isActive()) {
            throw new ConflictException(ErrorCode.API_KEY_ACTIVE,
                    "This key is still active and cannot be deleted; disable it first");
        }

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
     * @throws ValidationException for a missing, past or too distant expiry
     */
    private Instant requireExpiry(Instant expiresAt, boolean creating) {
        if (!rolesFeature.isEnabled()) {
            return expiresAt;
        }
        if (expiresAt == null) {
            if (creating) {
                throw new ValidationException("An API key needs an expiry: 30, 90 or 180 days, or a year");
            }
            return null;
        }
        Instant now = Instant.now();
        if (!expiresAt.isAfter(now)) {
            throw new ValidationException("An API key's expiry must be in the future");
        }
        if (expiresAt.isAfter(now.plus(MAX_LIFETIME))) {
            throw new ValidationException("An API key lives at most a year");
        }
        return expiresAt;
    }

    /**
     * A key the system disabled, or one past its expiry before the expiry job marks it, is never enabled or extended
     * (decision 14): the owner creates a new one. Regenerating is refused only for a key disabled because its owner's
     * access was reduced or the owner removed; an expired key may be regenerated with a new expiry.
     */
    private static void requireNotDisabledBySystem(ApiKey apiKey) {
        ApiKeyDisabledReason reason = disabledReasonOf(apiKey);
        if (reason != null) {
            throw new ConflictException(ErrorCode.ILLEGAL_STATE, "This key was disabled (" + reason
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
     * Rotates the caller's own key: a new key with a new secret, the same name, description, role and customers, and
     * the old key deleted. A key past its expiry may be rotated too, with a new expiry: its old secret stays dead. A
     * key the system disabled for any other reason is not. The key's role and customers are checked again against
     * what the owner may give now.
     *
     * @param expiresAt the new key's expiry; null keeps the old one, and is refused for a key past its expiry
     */
    public CreateApiKeyResponse regenerateApiKey(String keyId, String userId, Instant expiresAt) {
        log.info("Regenerating API key {} for user: {}", keyId, userId);

        ApiKey existingKey = apiKeyRepository.findByIdAndUserIdOrElseThrow(keyId, userId);
        boolean expired = disabledReasonOf(existingKey) == ApiKeyDisabledReason.EXPIRED;
        if (!expired) {
            requireNotDisabledBySystem(existingKey);
        } else if (expiresAt == null) {
            throw new ValidationException("This key has expired: give the new key an expiry");
        }

        // The new key gets the expiry rules too, checked before the old key goes: rotation never makes a key
        // without an expiry, or one beyond a year, once roles are on.
        Instant newExpiry = requireExpiry(expiresAt != null ? expiresAt : existingKey.getExpiresAt(), true);
        AccessAssignment access = existingKey.getAccess() == null ? null
                : accessOf(existingKey.getAccess().getRoleId(), customersOf(existingKey.getAccess()));

        apiKeyRepository.delete(existingKey);
        log.debug("Deleted old API key: {}", keyId);

        return buildAndSaveApiKey(userId, existingKey.getName(), existingKey.getDescription(), newExpiry, access);
    }

    /**
     * Build and save API key with generated credentials
     */
    private CreateApiKeyResponse buildAndSaveApiKey(String userId, String name, String description, Instant expiresAt,
                                                    AccessAssignment access) {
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
                .userId(userId)
                .enabled(true)
                .expiresAt(expiresAt)
                .access(access)
                .createdAt(now)
                .updatedAt(now)
                .createdBy(userId)
                .updatedBy(userId)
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