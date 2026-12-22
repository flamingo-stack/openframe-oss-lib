package com.openframe.client.service.rmm.watchdog;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class ExecutionTimeLimit {

    private static final String EXCEEDED_ERROR_FORMAT = "No result received within %d seconds; watchdog marked execution as failed";

    @Value("${openframe.rmm.execution.watchdog.grace-seconds:120}")
    private long graceSeconds;

    @Value("${openframe.rmm.execution.watchdog.threshold-seconds:600}")
    private long fallbackThresholdSeconds;

    public Instant latestDispatchToCheck(Instant now) {
        return now.minusSeconds(Math.min(graceSeconds, fallbackThresholdSeconds));
    }

    public boolean isExceeded(Instant runningSince, Integer timeoutSeconds, Instant now) {
        return runningSince != null && runningSince.isBefore(now.minusSeconds(secondsWithGrace(timeoutSeconds)));
    }

    public long secondsWithGrace(Integer timeoutSeconds) {
        return timeoutSeconds == null ? fallbackThresholdSeconds : timeoutSeconds + graceSeconds;
    }

    public long secondsWithoutGrace(Integer timeoutSeconds) {
        return timeoutSeconds == null ? fallbackThresholdSeconds : timeoutSeconds;
    }

    public String exceededError(Integer timeoutSeconds) {
        return EXCEEDED_ERROR_FORMAT.formatted(secondsWithGrace(timeoutSeconds));
    }
}
