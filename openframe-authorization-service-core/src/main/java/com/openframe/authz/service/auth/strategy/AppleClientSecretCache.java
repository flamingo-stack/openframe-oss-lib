package com.openframe.authz.service.auth.strategy;

import com.nimbusds.jwt.JWTParser;
import lombok.extern.slf4j.Slf4j;

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

/**
 * Minted Apple client secrets, kept until {@code refreshAhead} before they expire. One mint per key at a time; when a
 * refresh fails, the old secret is served for as long as it is still valid.
 */
@Slf4j
public class AppleClientSecretCache {

    private final Clock clock;
    private final Duration refreshAhead;
    private final ConcurrentMap<Object, Cached> secrets = new ConcurrentHashMap<>();
    private final ConcurrentMap<Object, Object> locks = new ConcurrentHashMap<>();

    public AppleClientSecretCache(Clock clock, Duration refreshAhead) {
        this.clock = clock;
        this.refreshAhead = refreshAhead;
    }

    public String get(Object key, Supplier<String> mint) {
        Cached cached = secrets.get(key);
        if (isFresh(cached)) {
            return cached.secret();
        }
        synchronized (locks.computeIfAbsent(key, k -> new Object())) {
            cached = secrets.get(key);
            if (isFresh(cached)) {
                return cached.secret();
            }
            try {
                Cached minted = Cached.of(mint.get());
                evictExpired();
                secrets.put(key, minted);
                return minted.secret();
            } catch (RuntimeException e) {
                if (cached != null && clock.instant().isBefore(cached.expiresAt())) {
                    log.warn("Could not refresh the Apple client secret, serving the current one until {}: {}",
                            cached.expiresAt(), e.getMessage());
                    return cached.secret();
                }
                throw e;
            }
        }
    }

    int size() {
        return secrets.size();
    }

    private boolean isFresh(Cached cached) {
        return cached != null && clock.instant().plus(refreshAhead).isBefore(cached.expiresAt());
    }

    // Keys change when a tenant's .p8 is re-encrypted or replaced; expired secrets are dropped so they do not pile up
    private void evictExpired() {
        Instant now = clock.instant();
        secrets.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
    }

    private record Cached(String secret, Instant expiresAt) {

        static Cached of(String secret) {
            try {
                return new Cached(secret, JWTParser.parse(secret).getJWTClaimsSet().getExpirationTime().toInstant());
            } catch (ParseException e) {
                throw new IllegalStateException("A minted Apple client secret is not a JWT", e);
            }
        }
    }
}
