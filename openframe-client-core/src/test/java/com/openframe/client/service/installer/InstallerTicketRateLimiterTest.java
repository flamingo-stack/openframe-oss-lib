package com.openframe.client.service.installer;

import com.openframe.client.exception.InstallerRateLimitedException;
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
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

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
class InstallerTicketRateLimiterTest {

    private static final String CLIENT_IP = "203.0.113.7";
    private static final String CODE_ID = "code-1";
    private static final String IP_RELATIVE_KEY = "installer-ticket:ip:" + Sha256.hex(CLIENT_IP);
    private static final String CODE_RELATIVE_KEY = "installer-ticket:code:" + CODE_ID;
    private static final String IP_KEY = "of:{tenant-1}:ip-counter";
    private static final String CODE_KEY = "of:{tenant-1}:code-counter";
    private static final String MESSAGE = "Too many requests. Try again later.";

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private OpenframeRedisKeyBuilder keyBuilder;
    @Spy
    private InstallerTicketProperties properties = new InstallerTicketProperties();

    @InjectMocks
    private InstallerTicketRateLimiter rateLimiter;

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
        InstallerRateLimitedException ex = assertThrows(InstallerRateLimitedException.class,
                () -> rateLimiter.checkIp(CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_RATE_LIMITED);
    }

    @Test
    void checkIp_configuredLimitAndWindow_appliedInPlaceOfTheDefaults() {
        // setup
        properties.setPerIpLimit(2);
        properties.setWindow(Duration.ofMinutes(5));
        stubIpCount(3, "300");

        // execution
        InstallerRateLimitedException ex = assertThrows(InstallerRateLimitedException.class,
                () -> rateLimiter.checkIp(CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
    }

    @Test
    void checkIp_redisUnavailable_noLimitApplied() {
        // setup
        when(keyBuilder.tenantKey(IP_RELATIVE_KEY)).thenReturn(IP_KEY);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of(IP_KEY)), eq("60")))
                .thenThrow(new RedisConnectionFailureException("down"));

        // execution
        // verifications
        assertThatCode(() -> rateLimiter.checkIp(CLIENT_IP)).doesNotThrowAnyException();
    }

    @Test
    void checkIp_redisReturnsNoCount_noLimitApplied() {
        // setup
        when(keyBuilder.tenantKey(IP_RELATIVE_KEY)).thenReturn(IP_KEY);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of(IP_KEY)), eq("60"))).thenReturn(null);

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
    @ValueSource(longs = {1, 30})
    void checkCode_countWithinTheDefaultLimit_passes(long count) {
        // setup
        stubCodeCount(count);

        // execution
        // verifications
        assertThatCode(() -> rateLimiter.checkCode(CODE_ID)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {31, 500})
    void checkCode_countOverTheDefaultLimit_throwsRateLimited(long count) {
        // setup
        stubCodeCount(count);

        // execution
        InstallerRateLimitedException ex = assertThrows(InstallerRateLimitedException.class,
                () -> rateLimiter.checkCode(CODE_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
    }

    @Test
    void checkCode_configuredLimit_appliedInPlaceOfTheDefault() {
        // setup
        properties.setPerCodeLimit(1);
        stubCodeCount(2);

        // execution
        InstallerRateLimitedException ex = assertThrows(InstallerRateLimitedException.class,
                () -> rateLimiter.checkCode(CODE_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
    }

    @Test
    void checkCode_redisUnavailable_noLimitApplied() {
        // setup
        when(keyBuilder.tenantKey(CODE_RELATIVE_KEY)).thenReturn(CODE_KEY);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of(CODE_KEY)), eq("60")))
                .thenThrow(new QueryTimeoutException("timed out"));

        // execution
        // verifications
        assertThatCode(() -> rateLimiter.checkCode(CODE_ID)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1, 999})
    void checkIp_windowShorterThanASecond_countedOverOneSecond(long windowMillis) {
        // setup
        properties.setWindow(Duration.ofMillis(windowMillis));
        stubIpCount(31, "1");

        // execution
        InstallerRateLimitedException ex = assertThrows(InstallerRateLimitedException.class,
                () -> rateLimiter.checkIp(CLIENT_IP));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(MESSAGE);
    }

    private void stubIpCount(long count, String windowSeconds) {
        when(keyBuilder.tenantKey(IP_RELATIVE_KEY)).thenReturn(IP_KEY);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of(IP_KEY)), eq(windowSeconds))).thenReturn(count);
    }

    private void stubCodeCount(long count) {
        when(keyBuilder.tenantKey(CODE_RELATIVE_KEY)).thenReturn(CODE_KEY);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of(CODE_KEY)), eq("60"))).thenReturn(count);
    }
}
