package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerLinkEmailLimitedException;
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
import java.util.function.Supplier;

@Component
@RequiredArgsConstructor
@Slf4j
public class InstallerLinkRateLimiter {

    private static final String IP_KEY_PREFIX = "installer-link:ip:";
    private static final String EMAIL_KEY = "installer-link:email";
    private static final Duration EMAIL_WINDOW = Duration.ofDays(1);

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
        check(IP_KEY_PREFIX + ipHash, window, limit, InstallerLinkRateLimitedException::new);
    }

    public void checkEmail() {
        int limit = installerLinkProperties.getEmailDailyLimit();
        check(EMAIL_KEY, EMAIL_WINDOW, limit, InstallerLinkEmailLimitedException::new);
    }

    private void check(String relativeKey, Duration window, int limit, Supplier<RuntimeException> refusal) {
        long count = countHit(relativeKey, window);
        if (count > limit) {
            throw refusal.get();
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
