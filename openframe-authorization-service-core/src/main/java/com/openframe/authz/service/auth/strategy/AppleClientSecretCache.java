package com.openframe.authz.service.auth.strategy;

import com.nimbusds.jwt.JWTParser;
import lombok.extern.slf4j.Slf4j;

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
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
        Object lock = locks.computeIfAbsent(key, k -> new Object());
        synchronized (lock) {
            cached = secrets.get(key);
            if (isFresh(cached)) {
                return cached.secret();
            }
            try {
                String secret = mint.get();
                Cached minted = Cached.of(secret);
                evictExpired();
                secrets.put(key, minted);
                return minted.secret();
            } catch (RuntimeException e) {
                if (isStillValid(cached)) {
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

    int lockCount() {
        return locks.size();
    }

    private boolean isFresh(Cached cached) {
        return cached != null && clock.instant().plus(refreshAhead).isBefore(cached.expiresAt());
    }

    private boolean isStillValid(Cached cached) {
        return cached != null && clock.instant().isBefore(cached.expiresAt());
    }

    // Keys change when a tenant's .p8 is re-encrypted or replaced; expired secrets and their locks are dropped so they
    // do not pile up. A caller still holding a dropped lock can at worst mint once more for the same key.
    private void evictExpired() {
        Instant now = clock.instant();
        secrets.entrySet().removeIf(entry -> {
            boolean expired = !now.isBefore(entry.getValue().expiresAt());
            if (expired) {
                locks.remove(entry.getKey());
            }
            return expired;
        });
    }

    private record Cached(String secret, Instant expiresAt) {

        static Cached of(String secret) {
            try {
                Date expiration = JWTParser.parse(secret).getJWTClaimsSet().getExpirationTime();
                return new Cached(secret, expiration.toInstant());
            } catch (ParseException e) {
                throw new IllegalStateException("A minted Apple client secret is not a JWT", e);
            }
        }
    }
}
