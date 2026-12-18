package com.openframe.authz.service.auth.strategy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;

import java.security.interfaces.ECPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static com.openframe.authz.support.TestTokens.ecKeyPair;
import static org.assertj.core.api.Assertions.assertThat;

/** CU-17tkuw6g459 PIT follow-up: expired secrets are dropped, live ones kept, parallel callers get one secret. */
class AppleClientSecretCacheEvictionTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");
    private static final ECPrivateKey KEY = (ECPrivateKey) ecKeyPair().getPrivate();

    private final AppleClientSecretCacheTest.MutableClock clock = new AppleClientSecretCacheTest.MutableClock(T0);
    private final AppleClientSecretCache cache = new AppleClientSecretCache(clock, Duration.ofMinutes(10));
    private final AtomicInteger mints = new AtomicInteger();

    private final Supplier<String> mint = () -> {
        mints.incrementAndGet();
        return secret(clock.instant().plus(Duration.ofHours(1)));
    };

    @Test
    void mintingForAnotherKeyKeepsTheLiveSecretsOfOtherKeys() {
        cache.get("a", mint);
        clock.set(T0.plus(Duration.ofMinutes(30)));
        cache.get("b", mint);

        cache.get("a", mint);

        assertThat(mints).hasValue(2);
        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void expiredSecretsAreDroppedWhenAnotherIsMinted() {
        cache.get("a", mint);
        clock.set(T0.plus(Duration.ofHours(2)));

        cache.get("b", mint);

        assertThat(cache.size()).isEqualTo(1);
    }

    // Review CU-17tkuw6g459 #5: the per-key locks go with the expired secrets, they do not pile up
    @Test
    void theLocksOfExpiredSecretsAreDroppedToo() {
        cache.get("a", mint);
        clock.set(T0.plus(Duration.ofHours(2)));

        cache.get("b", mint);

        assertThat(cache.lockCount()).isEqualTo(1);
    }

    @Test
    void parallelCallersAllGetTheOneMintedSecret() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Supplier<String> slowMint = () -> {
            mints.incrementAndGet();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return secret(T0.plus(Duration.ofHours(1)));
        };
        ExecutorService pool = Executors.newFixedThreadPool(6);
        Set<String> seen = new HashSet<>();
        try {
            List<Future<String>> calls = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                calls.add(pool.submit(() -> cache.get("k", slowMint)));
            }
            Thread.sleep(200);
            release.countDown();
            for (Future<String> call : calls) {
                seen.add(call.get(5, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(seen).hasSize(1);
        assertThat(seen.iterator().next()).isNotBlank();
        assertThat(mints).hasValue(1);
    }

    private static String secret(Instant expiresAt) {
        try {
            JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer("TEAM").issueTime(Date.from(T0))
                    .expirationTime(Date.from(expiresAt)).jwtID(String.valueOf(System.nanoTime())).build();
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID("KEY").build(), claims);
            jwt.sign(new ECDSASigner(KEY));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
