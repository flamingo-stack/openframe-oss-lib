package com.openframe.access;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;

/**
 * Tells every pod that a person's access or a tenant's roles changed, over a Redis channel, and evicts its own
 * cache on each message. Without Redis only the local cache is evicted, and other pods catch up within the
 * resolver's expiry.
 */
@Slf4j
@RequiredArgsConstructor
public class AccessCacheInvalidation implements MessageListener {

    /** The Redis channel every pod listens on. */
    public static final String CHANNEL = "access:invalidate";

    private static final String USER = "user";
    private static final String TENANT = "tenant";
    private static final String SEPARATOR = ":";

    private final AccessResolver resolver;

    /** Null without Redis: then only this pod is evicted. */
    private final StringRedisTemplate redis;

    /** A person's role, customers or status changed. */
    public void userChanged(String tenantId, String userId) {
        resolver.evictUser(tenantId, userId);
        publish(USER + SEPARATOR + tenantId + SEPARATOR + userId);
    }

    /** A role was edited, or an API key changed, in this tenant. */
    public void tenantChanged(String tenantId) {
        resolver.evictTenant(tenantId);
        publish(TENANT + SEPARATOR + tenantId);
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        String[] parts = body.split(SEPARATOR, 3);
        if (parts.length == 3 && USER.equals(parts[0])) {
            resolver.evictUser(parts[1], parts[2]);
        } else if (parts.length == 2 && TENANT.equals(parts[0])) {
            resolver.evictTenant(parts[1]);
        } else {
            log.warn("Ignoring access invalidation message: {}", body);
        }
    }

    private void publish(String body) {
        if (redis == null) {
            return;
        }
        try {
            redis.convertAndSend(CHANNEL, body);
        } catch (RuntimeException e) {
            log.warn("Failed to publish access invalidation, other pods catch up by expiry: {}", body, e);
        }
    }
}
