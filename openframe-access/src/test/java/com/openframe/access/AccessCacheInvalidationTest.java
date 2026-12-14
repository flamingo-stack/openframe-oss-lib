package com.openframe.access;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.RedisConnectionFailureException;

import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class AccessCacheInvalidationTest {

    @Mock private AccessResolver resolver;
    @Mock private StringRedisTemplate redis;

    @Test
    void userChanged_evictsHereAndTellsTheOtherPods() {
        new AccessCacheInvalidation(resolver, redis).userChanged("tenant-a", "u-1");

        verify(resolver).evictUser("tenant-a", "u-1");
        verify(redis).convertAndSend(AccessCacheInvalidation.CHANNEL, "user:tenant-a:u-1");
    }

    @Test
    void tenantChanged_evictsHereAndTellsTheOtherPods() {
        new AccessCacheInvalidation(resolver, redis).tenantChanged("tenant-a");

        verify(resolver).evictTenant("tenant-a");
        verify(redis).convertAndSend(AccessCacheInvalidation.CHANNEL, "tenant:tenant-a");
    }

    @Test
    void withoutRedisOnlyThisPodIsEvicted() {
        new AccessCacheInvalidation(resolver, null).userChanged("tenant-a", "u-1");

        verify(resolver).evictUser("tenant-a", "u-1");
    }

    @Test
    void aFailedPublishIsNotAnError() {
        doThrow(new RedisConnectionFailureException("down")).when(redis).convertAndSend(anyString(), anyString());

        new AccessCacheInvalidation(resolver, redis).tenantChanged("tenant-a");

        verify(resolver).evictTenant("tenant-a");
    }

    @Test
    void onMessage_evictsWhatTheMessageNames() {
        AccessCacheInvalidation invalidation = new AccessCacheInvalidation(resolver, redis);

        invalidation.onMessage(message("user:tenant-a:u-1"), null);
        invalidation.onMessage(message("tenant:tenant-b"), null);

        verify(resolver).evictUser("tenant-a", "u-1");
        verify(resolver).evictTenant("tenant-b");
    }

    @Test
    void onMessage_ignoresWhatItDoesNotUnderstand() {
        AccessCacheInvalidation invalidation = new AccessCacheInvalidation(resolver, redis);

        invalidation.onMessage(message("role:x"), null);
        invalidation.onMessage(message("user:only-two"), null);

        verifyNoInteractions(resolver);
    }

    private static DefaultMessage message(String body) {
        return new DefaultMessage(AccessCacheInvalidation.CHANNEL.getBytes(StandardCharsets.UTF_8),
                body.getBytes(StandardCharsets.UTF_8));
    }
}
