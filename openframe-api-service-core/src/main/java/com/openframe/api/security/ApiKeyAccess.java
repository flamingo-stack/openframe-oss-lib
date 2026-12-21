package com.openframe.api.security;

import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.Permissions;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * API keys: everyone works only with their own keys, Manage included; View is enough for one's own. This bean
 * answers for the operations on one key.
 */
@Component("apiKeyAccess")
@RequiredArgsConstructor
public class ApiKeyAccess {

    private final ApiKeyRepository apiKeyRepository;
    private final AccessCheck accessCheck;

    /**
     * Whether the caller may read, edit, delete or rotate the key {@code keyId}: API keys View (Manage includes it)
     * and owning the key. Manage gives no reach over other people's keys.
     */
    public boolean canUse(String keyId, Authentication authentication) {
        return accessCheck.has(authentication, Permissions.API_KEYS_VIEW) && isOwner(keyId, authentication);
    }

    /** Whether the caller owns the key {@code keyId}; false for an unknown key, a device or a missing id. */
    public boolean isOwner(String keyId, Authentication authentication) {
        String callerId = CallerIds.personId(authentication);
        if (callerId == null || !StringUtils.hasText(keyId)) {
            return false;
        }
        return apiKeyRepository.findByIdAndUserId(keyId, callerId).isPresent();
    }
}
