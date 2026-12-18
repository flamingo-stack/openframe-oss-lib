package com.openframe.data.redis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisWindowCountsTest {

    private static final String KEY = "openframe:tenant-1:installer-link:ip:abc";

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Captor
    private ArgumentCaptor<RedisScript<Long>> scriptCaptor;

    @Test
    void increment_firstHit_returnsTheCountRedisReturns() {
        // setup
        when(stringRedisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);

        // execution
        long count = RedisWindowCounts.increment(stringRedisTemplate, KEY, Duration.ofMinutes(1));

        // verifications
        assertThat(count).isEqualTo(1L);
    }

    @Test
    void increment_window_passesTheKeyAndTheWindowInSeconds() {
        // setup
        when(stringRedisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(3L);

        // execution
        RedisWindowCounts.increment(stringRedisTemplate, KEY, Duration.ofDays(1));

        // verifications
        verify(stringRedisTemplate).execute(scriptCaptor.capture(), eq(List.of(KEY)), eq("86400"));
        assertThat(scriptCaptor.getValue().getScriptAsString())
                .contains("INCR")
                .contains("EXPIRE");
    }

    @Test
    void increment_windowShorterThanASecond_usesOneSecond() {
        // setup
        when(stringRedisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);

        // execution
        RedisWindowCounts.increment(stringRedisTemplate, KEY, Duration.ofMillis(10));

        // verifications
        verify(stringRedisTemplate).execute(any(RedisScript.class), eq(List.of(KEY)), eq("1"));
    }

    @Test
    void increment_redisReturnsNothing_returnsZero() {
        // setup
        when(stringRedisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(null);

        // execution
        long count = RedisWindowCounts.increment(stringRedisTemplate, KEY, Duration.ofMinutes(1));

        // verifications
        assertThat(count).isZero();
    }
}
