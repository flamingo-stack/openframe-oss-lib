package com.openframe.authz.service.auth.strategy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;

import java.security.interfaces.ECPrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static com.openframe.authz.support.TestTokens.ecKeyPair;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Criteria 13, 14 and 15 of CU-17tkuw6g459. */
class AppleClientSecretCacheTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");
    private static final Duration TTL = Duration.ofHours(1);
    private static final ECPrivateKey KEY = (ECPrivateKey) ecKeyPair().getPrivate();

    private final MutableClock clock = new MutableClock(T0);
    private final AppleClientSecretCache cache = new AppleClientSecretCache(clock, Duration.ofMinutes(10));
    private final AtomicInteger mints = new AtomicInteger();

    private final Supplier<String> mint = () -> {
        mints.incrementAndGet();
        return secret(clock.instant(), clock.instant().plus(TTL));
    };

    private static final Supplier<String> KMS_DOWN = () -> {
        throw new IllegalStateException("Cloud KMS could not sign");
    };

    @Test
    void withinItsLifetimeTheSameSecretIsServedWithoutMintingAgain() {
        String first = cache.get("k", mint);
        clock.set(T0.plus(Duration.ofMinutes(30)));

        assertThat(cache.get("k", mint)).isEqualTo(first);
        assertThat(mints).hasValue(1);
    }

    @Test
    void withMoreThanTenMinutesLeftTheSecretIsKept() {
        String first = cache.get("k", mint);
        clock.set(T0.plus(Duration.ofMinutes(49)));

        assertThat(cache.get("k", mint)).isEqualTo(first);
        assertThat(mints).hasValue(1);
    }

    @Test
    void withLessThanTenMinutesLeftANewSecretIsMinted() {
        String first = cache.get("k", mint);
        clock.set(T0.plus(Duration.ofMinutes(51)));

        assertThat(cache.get("k", mint)).isNotEqualTo(first);
        assertThat(mints).hasValue(2);
    }

    @Test
    void whenTheEarlyRefreshFailsTheStillValidSecretIsServed() {
        String first = cache.get("k", mint);
        clock.set(T0.plus(Duration.ofMinutes(55)));

        assertThat(cache.get("k", KMS_DOWN)).isEqualTo(first);
    }

    @Test
    void whenTheSecretHasExpiredAndMintingFailsTheCallFails() {
        cache.get("k", mint);
        clock.set(T0.plus(Duration.ofMinutes(61)));

        assertThatThrownBy(() -> cache.get("k", KMS_DOWN)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cloud KMS could not sign");
    }

    @Test
    void aFailedMintIsNotCached() {
        assertThatThrownBy(() -> cache.get("k", KMS_DOWN)).isInstanceOf(IllegalStateException.class);

        cache.get("k", mint);
        assertThat(mints).hasValue(1);
    }

    @Test
    void differentKeysHoldDifferentSecrets() {
        String a = cache.get("a", mint);
        String b = cache.get("b", mint);

        assertThat(a).isNotEqualTo(b);
        assertThat(mints).hasValue(2);
    }

    @Test
    void parallelCallsForOneKeyMintOnce() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Supplier<String> slowMint = () -> {
            mints.incrementAndGet();
            await(release);
            return secret(T0, T0.plus(TTL));
        };
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<String>> calls = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                calls.add(pool.submit(() -> cache.get("k", slowMint)));
            }
            Thread.sleep(200);
            release.countDown();
            for (Future<String> call : calls) {
                call.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(mints).hasValue(1);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String secret(Instant issuedAt, Instant expiresAt) {
        try {
            JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer("TEAM").subject("client")
                    .issueTime(Date.from(issuedAt)).expirationTime(Date.from(expiresAt))
                    .jwtID(String.valueOf(System.nanoTime())).build();
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID("KEY").build(), claims);
            jwt.sign(new ECDSASigner(KEY));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static final class MutableClock extends Clock {

        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
