package com.openframe.access;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Evicts a changed person or tenant from this pod's cache and tells the other pods, which evict it on their side
 * through {@link #onRemoteChange(String)}.
 */
@Slf4j
@RequiredArgsConstructor
public class AccessCacheInvalidation {

    private static final String USER = "user";
    private static final String TENANT = "tenant";
    private static final String SEPARATOR = ":";

    /** This pod's cache. */
    private final AccessResolver resolver;

    /** Tells the other pods; {@link AccessChangePublisher#LOCAL_ONLY} without Redis. */
    private final AccessChangePublisher publisher;

    /** A person's role, customers or status changed. */
    public void userChanged(String tenantId, String userId) {
        resolver.evictUser(tenantId, userId);
        publisher.publish(USER + SEPARATOR + tenantId + SEPARATOR + userId);
    }

    /** A role was edited, or an API key changed, in this tenant. */
    public void tenantChanged(String tenantId) {
        resolver.evictTenant(tenantId);
        publisher.publish(TENANT + SEPARATOR + tenantId);
    }

    /** Evicts what another pod's message names; a message it does not understand is logged and ignored. */
    public void onRemoteChange(String message) {
        String[] parts = message.split(SEPARATOR, 3);
        if (isUserMessage(parts)) {
            resolver.evictUser(parts[1], parts[2]);
        } else if (isTenantMessage(parts)) {
            resolver.evictTenant(parts[1]);
        } else {
            log.warn("Ignoring access invalidation message: {}", message);
        }
    }

    /** {@code user:<tenant>:<user>}. */
    private static boolean isUserMessage(String[] parts) {
        return parts.length == 3 && USER.equals(parts[0]);
    }

    /** {@code tenant:<tenant>}. */
    private static boolean isTenantMessage(String[] parts) {
        return parts.length == 2 && TENANT.equals(parts[0]);
    }
}
