package com.openframe.data.redis;

import lombok.experimental.UtilityClass;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;

@UtilityClass
public class RedisWindowCounts {

    private static final long MIN_WINDOW_SECONDS = 1;
    private static final RedisScript<Long> INCREMENT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 or redis.call('TTL', KEYS[1]) == -1 then
              redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return count""", Long.class);

    public static long increment(StringRedisTemplate stringRedisTemplate, String key, Duration window) {
        long windowSeconds = Math.max(MIN_WINDOW_SECONDS, window.toSeconds());
        List<String> keys = List.of(key);
        String expiry = String.valueOf(windowSeconds);
        Long count = stringRedisTemplate.execute(INCREMENT, keys, expiry);
        return count == null ? 0 : count;
    }
}
