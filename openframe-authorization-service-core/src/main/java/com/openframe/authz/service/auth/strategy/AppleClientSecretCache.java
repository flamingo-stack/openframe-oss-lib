package com.openframe.authz.service.auth.strategy;

import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;

/** Minted Apple client secrets, kept until shortly before they expire. */
public class AppleClientSecretCache {

    private final Clock clock;
    private final Duration refreshAhead;

    public AppleClientSecretCache(Clock clock, Duration refreshAhead) {
        this.clock = clock;
        this.refreshAhead = refreshAhead;
    }

    public String get(Object key, Supplier<String> mint) {
        throw new UnsupportedOperationException("not implemented");
    }
}
