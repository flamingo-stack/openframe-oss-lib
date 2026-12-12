package com.openframe.client.service.installer;

import com.openframe.client.exception.InstallerRateLimitedException;
import com.openframe.core.util.Sha256;
import com.openframe.data.redis.OpenframeRedisKeyBuilder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class InstallerTicketRateLimiter {

    private static final String IP_KEY_PREFIX = "installer-ticket:ip:";
    private static final String CODE_KEY_PREFIX = "installer-ticket:code:";
    private static final long MIN_WINDOW_SECONDS = 1;
    private static final RedisScript<Long> INCREMENT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 or redis.call('TTL', KEYS[1]) == -1 then
              redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return count""", Long.class);

    private final StringRedisTemplate stringRedisTemplate;
    private final OpenframeRedisKeyBuilder openframeRedisKeyBuilder;
    private final InstallerTicketProperties installerTicketProperties;

    public void checkIp(String clientIp) {
        if (!StringUtils.hasText(clientIp)) {
            return;
        }
        String ipHash = Sha256.hex(clientIp);
        int limit = installerTicketProperties.getPerIpLimit();
        check(IP_KEY_PREFIX + ipHash, limit);
    }

    public void checkCode(String codeId) {
        int limit = installerTicketProperties.getPerCodeLimit();
        check(CODE_KEY_PREFIX + codeId, limit);
    }

    private void check(String relativeKey, int limit) {
        long count = countHit(relativeKey);
        if (count > limit) {
            throw new InstallerRateLimitedException();
        }
    }

    private long countHit(String relativeKey) {
        try {
            String key = openframeRedisKeyBuilder.tenantKey(relativeKey);
            long windowSeconds = Math.max(MIN_WINDOW_SECONDS, installerTicketProperties.getWindow().toSeconds());
            Long count = stringRedisTemplate.execute(INCREMENT, List.of(key), String.valueOf(windowSeconds));
            return count == null ? 0 : count;
        } catch (RuntimeException e) {
            log.warn("Installer ticket rate limit not applied: {}", e.toString());
            return 0;
        }
    }
}
