package com.openframe.access;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;

import java.nio.charset.StandardCharsets;

/** Passes messages from the channel to this pod's invalidation. */
@RequiredArgsConstructor
public class RedisAccessChangeListener implements MessageListener {

    private final AccessCacheInvalidation invalidation;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        invalidation.onRemoteChange(new String(message.getBody(), StandardCharsets.UTF_8));
    }
}
