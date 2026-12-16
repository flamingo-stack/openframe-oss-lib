package com.openframe.access;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class AccessCacheInvalidationTest {

    @Mock private AccessResolver resolver;
    @Mock private AccessChangePublisher publisher;
    @Mock private StringRedisTemplate redis;

    @Test
    void userChanged_evictsHereAndTellsTheOtherPods() {
        new AccessCacheInvalidation(resolver, publisher).userChanged("tenant-a", "u-1");

        verify(resolver).evictUser("tenant-a", "u-1");
        verify(publisher).publish("user:tenant-a:u-1");
    }

    @Test
    void tenantChanged_evictsHereAndTellsTheOtherPods() {
        new AccessCacheInvalidation(resolver, publisher).tenantChanged("tenant-a");

        verify(resolver).evictTenant("tenant-a");
        verify(publisher).publish("tenant:tenant-a");
    }

    @Test
    void withoutRedisOnlyThisPodIsEvicted() {
        new AccessCacheInvalidation(resolver, AccessChangePublisher.LOCAL_ONLY).userChanged("tenant-a", "u-1");

        verify(resolver).evictUser("tenant-a", "u-1");
    }

    @Test
    void onRemoteChange_evictsWhatTheMessageNames() {
        AccessCacheInvalidation invalidation = new AccessCacheInvalidation(resolver, publisher);

        invalidation.onRemoteChange("user:tenant-a:u-1");
        invalidation.onRemoteChange("tenant:tenant-b");

        verify(resolver).evictUser("tenant-a", "u-1");
        verify(resolver).evictTenant("tenant-b");
        verifyNoInteractions(publisher);
    }

    @Test
    void onRemoteChange_ignoresWhatItDoesNotUnderstand() {
        AccessCacheInvalidation invalidation = new AccessCacheInvalidation(resolver, publisher);

        invalidation.onRemoteChange("role:x");
        invalidation.onRemoteChange("user:only-two");
        invalidation.onRemoteChange("tenant:a:b");

        verifyNoInteractions(resolver);
    }

    @Test
    void theRedisPublisherSendsOnTheChannel() {
        new RedisAccessChangePublisher(redis).publish("tenant:tenant-a");

        verify(redis).convertAndSend(RedisAccessChangePublisher.CHANNEL, "tenant:tenant-a");
    }

    @Test
    void aFailedPublishIsNotAnError() {
        doThrow(new RedisConnectionFailureException("down")).when(redis).convertAndSend(anyString(), anyString());

        assertThatCode(() -> new RedisAccessChangePublisher(redis).publish("tenant:tenant-a")).doesNotThrowAnyException();
    }

    @Test
    void theRedisListenerHandsTheMessageOn() {
        AccessCacheInvalidation invalidation = new AccessCacheInvalidation(resolver, publisher);

        new RedisAccessChangeListener(invalidation).onMessage(message("user:tenant-a:u-1"), null);

        verify(resolver).evictUser("tenant-a", "u-1");
    }

    private static DefaultMessage message(String body) {
        return new DefaultMessage(RedisAccessChangePublisher.CHANNEL.getBytes(StandardCharsets.UTF_8),
                body.getBytes(StandardCharsets.UTF_8));
    }
}
