package com.openframe.gateway.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.openframe.gateway.security.tenant.IssuerUrlProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TenantIssuerTokenDecoderNotBeforeTest {

    private static final String ISSUER = "https://shared.example.com/sas/tenant-1";
    private static final Instant NOW = Instant.parse("2026-12-23T20:00:00Z");
    private static final long LIFETIME_SECONDS = 900;
    private static final String TOKEN = encoded("{\"alg\":\"RS256\",\"typ\":\"JWT\"}") + "."
            + encoded("{\"iss\":\"https://shared.example.com/sas/tenant-1\"}") + ".c2lnbmF0dXJl";

    @Mock
    private IssuerUrlProvider issuerUrlProvider;
    @Mock
    private ReactiveJwtDecoder signatureDecoder;

    private TenantIssuerTokenDecoder decoder;

    @BeforeEach
    void setUp() {
        LoadingCache<String, ReactiveJwtDecoder> issuerDecoders = Caffeine.newBuilder().build(issuer -> signatureDecoder);
        Cache<String, Boolean> unreachableIssuers = Caffeine.newBuilder().build();
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        decoder = new TenantIssuerTokenDecoder(issuerUrlProvider, issuerDecoders, unreachableIssuers, clock);
    }

    @ParameterizedTest
    @ValueSource(longs = {-900, -1, 0, 30, 60})
    void decode_notBeforeIsPastOrAheadWithinTheClockSkew_itsClaimsReturned(long secondsAhead) {
        // setup
        Instant notBefore = NOW.plusSeconds(secondsAhead);
        Jwt verified = verifiedTokenValidFrom(notBefore);
        when(issuerUrlProvider.accepts(ISSUER)).thenReturn(true);
        when(signatureDecoder.decode(TOKEN)).thenReturn(Mono.just(verified));

        // execution
        Mono<Jwt> decoded = decoder.decode(TOKEN);

        // verifications
        StepVerifier.create(decoded)
                .expectNext(verified)
                .verifyComplete();
    }

    @Test
    void decode_notBeforeIsAheadBeyondTheClockSkew_refusedAsNotYetValid() {
        // setup
        Instant notBefore = NOW.plusSeconds(61);
        Jwt verified = verifiedTokenValidFrom(notBefore);
        when(issuerUrlProvider.accepts(ISSUER)).thenReturn(true);
        when(signatureDecoder.decode(TOKEN)).thenReturn(Mono.just(verified));

        // execution
        Mono<Jwt> decoded = decoder.decode(TOKEN);

        // verifications
        StepVerifier.create(decoded)
                .expectErrorSatisfies(failure -> assertThat(failure)
                        .isInstanceOf(BadJwtException.class)
                        .hasMessage("The token is not valid before 2026-12-23T20:01:01Z"))
                .verify();
    }

    private static Jwt verifiedTokenValidFrom(Instant notBefore) {
        Instant issuedAt = NOW.minusSeconds(LIFETIME_SECONDS);
        Instant expiresAt = NOW.plusSeconds(LIFETIME_SECONDS);
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .issuer(ISSUER)
                .issuedAt(issuedAt)
                .notBefore(notBefore)
                .expiresAt(expiresAt)
                .build();
    }

    private static String encoded(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
