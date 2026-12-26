package com.openframe.gateway.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.gateway.security.tenant.IssuerUrlProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import reactor.core.publisher.Mono;

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import static org.springframework.util.StringUtils.hasText;

@Slf4j
@RequiredArgsConstructor
public class TenantIssuerTokenDecoder {

    private static final Duration CLOCK_SKEW = Duration.ofSeconds(60);

    private final IssuerUrlProvider issuerUrlProvider;
    private final LoadingCache<String, ReactiveJwtDecoder> issuerDecoders;
    private final Cache<String, Boolean> unreachableIssuers;
    private final Clock clock;

    public Mono<Jwt> decode(String token) {
        return Mono.fromSupplier(() -> acceptedIssuerOf(token))
                .flatMap(issuer -> verifiedByItsIssuer(token, issuer))
                .map(this::requireWithinItsLifetime);
    }

    private Mono<Jwt> verifiedByItsIssuer(String token, String issuer) {
        if (unreachableIssuers.getIfPresent(issuer) != null) {
            JwtException unreachable = new JwtException("The token's issuer is unreachable: " + issuer);
            return Mono.error(unreachable);
        }
        ReactiveJwtDecoder decoder = issuerDecoders.get(issuer);
        return decoder.decode(token)
                .onErrorMap(TenantIssuerTokenDecoder::isUnverifiedSignature,
                        TenantIssuerTokenDecoder::unverifiedSignature)
                .doOnError(TenantIssuerTokenDecoder::isIssuerUnreachable,
                        failure -> rememberUnreachable(issuer, failure));
    }

    private static boolean isIssuerUnreachable(Throwable failure) {
        return failure instanceof JwtException && !(failure instanceof BadJwtException);
    }

    private void rememberUnreachable(String issuer, Throwable failure) {
        Throwable cause = NestedExceptionUtils.getMostSpecificCause(failure);
        log.warn("Token issuer {} unreachable, not asked again for a while: {}", issuer, cause.toString());
        unreachableIssuers.put(issuer, Boolean.TRUE);
    }

    private static boolean isUnverifiedSignature(Throwable failure) {
        return failure.getCause() instanceof BadJOSEException;
    }

    private static BadJwtException unverifiedSignature(Throwable failure) {
        return new BadJwtException("The token's signature is not verified", failure);
    }

    private String acceptedIssuerOf(String token) {
        String issuer = issuerOf(token);
        if (!issuerUrlProvider.accepts(issuer)) {
            throw new BadJwtException("The token's issuer is not accepted");
        }
        return issuer;
    }

    private static String issuerOf(String token) {
        if (!hasText(token)) {
            throw new BadJwtException("No token");
        }
        try {
            JWT parsed = JWTParser.parse(token);
            return issuerOfSigned(parsed);
        } catch (ParseException malformed) {
            throw new BadJwtException("The token is malformed", malformed);
        }
    }

    private static String issuerOfSigned(JWT parsed) throws ParseException {
        if (!(parsed instanceof SignedJWT)) {
            throw new BadJwtException("The token is not signed");
        }
        JWTClaimsSet claims = parsed.getJWTClaimsSet();
        return claims.getIssuer();
    }

    private Jwt requireWithinItsLifetime(Jwt jwt) {
        Instant expiresAt = jwt.getExpiresAt();
        if (expiresAt == null) {
            throw new BadJwtException("The token carries no expiry");
        }
        Instant now = clock.instant();
        if (isPast(expiresAt, now)) {
            throw new TenantTokenExpiredException("The token expired at " + expiresAt);
        }
        Instant notBefore = jwt.getNotBefore();
        if (isAhead(notBefore, now)) {
            throw new BadJwtException("The token is not valid before " + notBefore);
        }
        return jwt;
    }

    private static boolean isPast(Instant expiresAt, Instant now) {
        Instant latestAccepted = expiresAt.plus(CLOCK_SKEW);
        return now.isAfter(latestAccepted);
    }

    private static boolean isAhead(Instant notBefore, Instant now) {
        if (notBefore == null) {
            return false;
        }
        Instant earliestAccepted = notBefore.minus(CLOCK_SKEW);
        return now.isBefore(earliestAccepted);
    }
}
