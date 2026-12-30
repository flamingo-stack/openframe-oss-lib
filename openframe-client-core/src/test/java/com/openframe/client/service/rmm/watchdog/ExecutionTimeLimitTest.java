package com.openframe.client.service.rmm.watchdog;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionTimeLimitTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    private final ExecutionTimeLimit executionTimeLimit = new ExecutionTimeLimit();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(executionTimeLimit, "graceSeconds", 120L);
        ReflectionTestUtils.setField(executionTimeLimit, "fallbackThresholdSeconds", 600L);
    }

    @ParameterizedTest
    @CsvSource({
            "60, 181, true",
            "60, 180, false",
            ", 601, true",
            ", 600, false"
    })
    void isExceeded_ownTimeoutPlusGraceOrTheFallback_countedFromTheStart(Integer timeoutSeconds, long ranForSeconds,
                                                                         boolean expected) {
        // execution
        boolean exceeded = executionTimeLimit.isExceeded(NOW.minusSeconds(ranForSeconds), timeoutSeconds, NOW);

        // verifications
        assertThat(exceeded).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "60, No answer in 1 minutes",
            ", No answer in 10 minutes"
    })
    void noAnswerReason_ownTimeoutOrTheFallback_noGraceAdded(Integer timeoutSeconds, String expected) {
        // execution
        String reason = executionTimeLimit.noAnswerReason(timeoutSeconds);

        // verifications
        assertThat(reason).isEqualTo(expected);
    }

    @Test
    void latestDispatchToCheck_graceShorterThanTheFallback_theShorterOneSoNothingIsMissed() {
        // execution
        Instant latestDispatch = executionTimeLimit.latestDispatchToCheck(NOW);

        // verifications
        assertThat(latestDispatch).isEqualTo(Instant.parse("2026-12-23T09:58:00Z"));
    }
}
