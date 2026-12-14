package com.openframe.access;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;

import java.nio.charset.StandardCharsets;

/** Hands each message on {@link RedisAccessChangePublisher#CHANNEL} to this pod's cache invalidation. */
@RequiredArgsConstructor
public class RedisAccessChangeListener implements MessageListener {

    /** Evicts what each message names. */
    private final AccessCacheInvalidation invalidation;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        invalidation.onRemoteChange(new String(message.getBody(), StandardCharsets.UTF_8));
    }
}
