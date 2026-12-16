package com.openframe.access;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Publishes access changes on Redis; a failed publish is only logged. */
@Slf4j
@RequiredArgsConstructor
public class RedisAccessChangePublisher implements AccessChangePublisher {

    /** The Redis channel every pod listens on. */
    public static final String CHANNEL = "access:invalidate";

    private final StringRedisTemplate redis;

    @Override
    public void publish(String message) {
        try {
            redis.convertAndSend(CHANNEL, message);
        } catch (RuntimeException e) {
            log.warn("Failed to publish access invalidation, other pods catch up by expiry: {}", message, e);
        }
    }
}
