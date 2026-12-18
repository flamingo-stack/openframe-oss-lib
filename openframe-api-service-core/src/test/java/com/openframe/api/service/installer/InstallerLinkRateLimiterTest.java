package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerLinkEmailLimitedException;
import com.openframe.api.exception.InstallerLinkRateLimitedException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.util.Sha256;
import com.openframe.data.redis.OpenframeRedisKeyBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstallerLinkRateLimiterTest {

    private static final String CLIENT_IP = "203.0.113.7";
    private static final String IP_RELATIVE_KEY = "installer-link:ip:" + Sha256.hex(CLIENT_IP);
    private static final String EMAIL_RELATIVE_KEY = "installer-link:email";
    private static final String IP_KEY = "of:{tenant-1}:ip-counter";
    private static final String EMAIL_KEY = "of:{tenant-1}:email-counter";
    private static final String ONE_DAY = "86400";

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private OpenframeRedisKeyBuilder keyBuilder;
    @Spy
    private InstallerLinkProperties properties = new InstallerLinkProperties();

    @InjectMocks
    private InstallerLinkRateLimiter rateLimiter;

    @ParameterizedTest
    @ValueSource(longs = {1, 29, 30})
    void checkIp_countWithinTheDefaultLimit_passes(long count) {
        // setup
        stubIpCount(count, "60");

        // execution
        // verifications
        assertThatCode(() -> rateLimiter.checkIp(CLIENT_IP)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {31, 500})
    void checkIp_countOverTheDefaultLimit_throwsRateLimited(long count) {
        // setup
        stubIpCount(count, "60");

        // execution
        InstallerLinkRateLimitedException ex = assertThrows(InstallerLinkRateLimitedException.class,
                () -> rateLimiter.checkIp(CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Too many requests. Try again later.");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_RATE_LIMITED);
        assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void checkIp_configuredLimitAndWindow_appliedInPlaceOfTheDefaults() {
        // setup
        properties.setPerIpLimit(2);
        properties.setWindow(Duration.ofMinutes(5));
        stubIpCount(3, "300");

        // execution
        InstallerLinkRateLimitedException ex = assertThrows(InstallerLinkRateLimitedException.class,
                () -> rateLimiter.checkIp(CLIENT_IP));

        // verifications
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_RATE_LIMITED);
    }

    @Test
    void checkIp_redisUnavailable_noLimitApplied() {
        // setup
        when(keyBuilder.tenantKey(IP_RELATIVE_KEY)).thenReturn(IP_KEY);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of(IP_KEY)), eq("60")))
                .thenThrow(new RedisConnectionFailureException("redis is down"));

        // execution
        // verifications
        assertThatCode(() -> rateLimiter.checkIp(CLIENT_IP)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void checkIp_addressUnknown_noCounterTouched(String clientIp) {
        // setup

        // execution
        rateLimiter.checkIp(clientIp);

        // verifications
        verifyNoInteractions(redisTemplate);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 49, 50})
    void checkEmail_countWithinTheDefaultDailyLimit_passes(long count) {
        // setup
        stubEmailCount(count);

        // execution
        // verifications
        assertThatCode(() -> rateLimiter.checkEmail()).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {51, 500})
    void checkEmail_countOverTheDefaultDailyLimit_throwsEmailLimited(long count) {
        // setup
        stubEmailCount(count);

        // execution
        InstallerLinkEmailLimitedException ex = assertThrows(InstallerLinkEmailLimitedException.class,
                () -> rateLimiter.checkEmail());

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Too many installer emails today. Copy the link instead.");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_LINK_EMAIL_LIMITED);
        assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void checkEmail_configuredDailyLimit_appliedInPlaceOfTheDefault() {
        // setup
        properties.setEmailDailyLimit(2);
        stubEmailCount(3);

        // execution
        InstallerLinkEmailLimitedException ex = assertThrows(InstallerLinkEmailLimitedException.class,
                () -> rateLimiter.checkEmail());

        // verifications
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_LINK_EMAIL_LIMITED);
    }

    @Test
    void checkEmail_redisUnavailable_noLimitApplied() {
        // setup
        when(keyBuilder.tenantKey(EMAIL_RELATIVE_KEY)).thenReturn(EMAIL_KEY);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of(EMAIL_KEY)), eq(ONE_DAY)))
                .thenThrow(new RedisConnectionFailureException("redis is down"));

        // execution
        // verifications
        assertThatCode(() -> rateLimiter.checkEmail()).doesNotThrowAnyException();
    }

    private void stubIpCount(long count, String windowSeconds) {
        when(keyBuilder.tenantKey(IP_RELATIVE_KEY)).thenReturn(IP_KEY);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of(IP_KEY)), eq(windowSeconds))).thenReturn(count);
    }

    private void stubEmailCount(long count) {
        when(keyBuilder.tenantKey(EMAIL_RELATIVE_KEY)).thenReturn(EMAIL_KEY);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of(EMAIL_KEY)), eq(ONE_DAY))).thenReturn(count);
    }
}
