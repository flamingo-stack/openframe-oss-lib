package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerLinkRateLimitedException;
import com.openframe.core.util.Sha256;
import com.openframe.data.redis.OpenframeRedisKeyBuilder;
import com.openframe.data.redis.RedisWindowCounts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;

@Component
@RequiredArgsConstructor
@Slf4j
public class InstallerLinkRateLimiter {

    private static final String IP_KEY_PREFIX = "installer-link:ip:";

    private final StringRedisTemplate stringRedisTemplate;
    private final OpenframeRedisKeyBuilder openframeRedisKeyBuilder;
    private final InstallerLinkProperties installerLinkProperties;

    public void checkIp(String clientIp) {
        if (!StringUtils.hasText(clientIp)) {
            return;
        }
        String ipHash = Sha256.hex(clientIp);
        int limit = installerLinkProperties.getPerIpLimit();
        Duration window = installerLinkProperties.getWindow();
        long count = countHit(IP_KEY_PREFIX + ipHash, window);
        if (count > limit) {
            throw new InstallerLinkRateLimitedException();
        }
    }

    private long countHit(String relativeKey, Duration window) {
        try {
            String key = openframeRedisKeyBuilder.tenantKey(relativeKey);
            return RedisWindowCounts.increment(stringRedisTemplate, key, window);
        } catch (RuntimeException e) {
            log.warn("Installer link rate limit not applied", e);
            return 0;
        }
    }
}
