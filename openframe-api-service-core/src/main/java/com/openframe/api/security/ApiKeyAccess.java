package com.openframe.api.security;

import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.Permissions;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * API keys: View works on one's own keys, Manage on every key of the tenant. This bean answers for the operations
 * on one key.
 */
@Component("apiKeyAccess")
@RequiredArgsConstructor
public class ApiKeyAccess {

    private final ApiKeyRepository apiKeyRepository;
    private final AccessCheck accessCheck;

    /** Whether the caller may read, edit, delete or rotate the key {@code keyId}: Manage, or View and owning it. */
    public boolean canUse(String keyId, Authentication authentication) {
        if (managesEveryKey(authentication)) {
            return true;
        }
        return accessCheck.has(authentication, Permissions.API_KEYS_VIEW) && isOwner(keyId, authentication);
    }

    /** Whether the caller works on every key of the tenant (API keys Manage), not only their own. */
    public boolean managesEveryKey(Authentication authentication) {
        return accessCheck.has(authentication, Permissions.API_KEYS_MANAGE);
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
