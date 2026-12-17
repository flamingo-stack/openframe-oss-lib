package com.openframe.api.security;

import com.openframe.data.repository.apikey.ApiKeyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * API keys: View works on one's own keys, Manage on every key of the tenant. This bean answers "is it mine" for
 * the operations on one key.
 */
@Component("apiKeyAccess")
@RequiredArgsConstructor
public class ApiKeyAccess {

    private final ApiKeyRepository apiKeyRepository;

    /** Whether the caller owns the key {@code keyId}; false for an unknown key, a device or a missing id. */
    public boolean isOwner(String keyId, Authentication authentication) {
        String callerId = CallerIds.personId(authentication);
        if (callerId == null || keyId == null) {
            return false;
        }
        return apiKeyRepository.findByIdAndUserId(keyId, callerId).isPresent();
    }
}
