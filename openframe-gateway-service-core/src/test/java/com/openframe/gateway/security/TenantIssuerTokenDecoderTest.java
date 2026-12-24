package com.openframe.gateway.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.gateway.security.revocation.RevokedKeyRegistry;
import com.openframe.gateway.security.tenant.IssuerUrlProvider;
import com.openframe.security.jwt.PersonTokenClaims;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TenantIssuerTokenDecoderTest {

    private static final int KEY_SIZE = 2048;
    private static final String KEY_ID = "tenant-kid-1";
    private static final String UNKNOWN_KEY_ID = "tenant-kid-2";
    private static final String TENANT_ID = "a1b2c3d4-e5f6-7a8b-9c0d-1e2f3a4b5c6d";
    private static final String OTHER_TENANT_ID = "b2c3d4e5-f6a7-8b9c-0d1e-2f3a4b5c6d7e";
    private static final String ACCOUNT_ID = "account-1";
    private static final String PERSON_ID = "profile-1";
    private static final String SESSION_ID = "session-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String DISCOVERY_PATH = "/.well-known/openid-configuration";
    private static final String KEYS_PATH = "/jwks";
    private static final String UNSIGNED_TOKEN = "eyJhbGciOiJub25lIn0.eyJ0ZW5hbnRfaWQiOiJ0ZW5hbnQtYSJ9.";
    private static final long NO_BODY = -1;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Duration LIFETIME = Duration.ofSeconds(900);
    private static final Duration WITHIN_CLOCK_SKEW = Duration.ofSeconds(30);
    private static final Duration PAST_CLOCK_SKEW = Duration.ofSeconds(300);

    @Mock private IssuerUrlProvider issuerUrlProvider;

    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
    private final Logger decoderLogger = (Logger) LoggerFactory.getLogger(TenantIssuerTokenDecoder.class);
    private HttpServer server;
    private ExecutorService serverThreads;
    private AtomicInteger issuerRequests;
    private Set<String> issuersDown;
    private String serverUrl;
    private String issuer;
    private RSAKey key;
    private RSAKey foreignKey;
    private RevokedKeyRegistry revokedKeyRegistry;
    private JwtAuthConfig config;
    private TenantIssuerTokenDecoder decoder;

    @BeforeEach
    void setUp() throws IOException, JOSEException {
        key = new RSAKeyGenerator(KEY_SIZE).keyID(KEY_ID).generate();
        foreignKey = new RSAKeyGenerator(KEY_SIZE).keyID(KEY_ID).generate();
        issuerRequests = new AtomicInteger();
        issuersDown = ConcurrentHashMap.newKeySet();
        serverThreads = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(serverThreads);
        server.createContext("/", this::serveIssuer);
        server.start();
        serverUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        issuer = serverUrl + "/sas/" + TENANT_ID;
        revokedKeyRegistry = new RevokedKeyRegistry(Duration.ofHours(1));

        config = new JwtAuthConfig();
        ReflectionTestUtils.setField(config, "expireAfter", Duration.ofMinutes(30));
        ReflectionTestUtils.setField(config, "refreshAfter", Duration.ofMinutes(10));
        ReflectionTestUtils.setField(config, "maximumSize", 100L);
        ReflectionTestUtils.setField(config, "discoveryConnectTimeout", Duration.ofSeconds(1));
        ReflectionTestUtils.setField(config, "discoveryResponseTimeout", Duration.ofSeconds(2));
        ReflectionTestUtils.setField(config, "discoveryFailureTtl", Duration.ofMinutes(1));
        ReflectionTestUtils.setField(config, "discoveryMaxIdleTime", Duration.ofSeconds(60));
        ReflectionTestUtils.setField(config, "discoveryMaxLifeTime", Duration.ofMinutes(5));
        decoder = config.tenantIssuerTokenDecoder(issuerUrlProvider, revokedKeyRegistry);
        logAppender.start();
        decoderLogger.addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        decoderLogger.detachAppender(logAppender);
        server.stop(0);
        serverThreads.shutdownNow();
    }

    @Test
    void decode_validTokenOfAnAcceptedIssuer_itsClaimsReturned() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().plus(LIFETIME);
        String token = personToken(key, expiresAt);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);

        // execution
        Jwt jwt = decoder.decode(token).block(TIMEOUT);

        // verifications
        assertThat(jwt.getClaims())
                .containsEntry(PersonTokenClaims.TOKEN_USE, PersonTokenClaims.CLIENT_PERSON)
                .containsEntry(PersonTokenClaims.TENANT_ID, TENANT_ID)
                .containsEntry(PersonTokenClaims.MACHINE_ID, MACHINE_ID)
                .containsEntry(PersonTokenClaims.PERSON_ID, PERSON_ID)
                .containsEntry(PersonTokenClaims.SESSION_ID, SESSION_ID);
        assertThat(jwt.getIssuer()).hasToString(issuer);
    }

    @Test
    void decode_tokenExpiredLongAgo_tenantTokenExpired() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().minus(PAST_CLOCK_SKEW);
        String token = personToken(key, expiresAt);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);

        // execution
        TenantTokenExpiredException refusal = assertThrows(TenantTokenExpiredException.class,
                () -> decoder.decode(token).block(TIMEOUT));

        // verifications
        assertThat(refusal.getMessage()).contains("expired");
    }

    @Test
    void decode_tokenExpiredWithinTheClockSkewOfBearerTokens_itsClaimsReturned() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().minus(WITHIN_CLOCK_SKEW);
        String token = personToken(key, expiresAt);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);

        // execution
        Jwt jwt = decoder.decode(token).block(TIMEOUT);

        // verifications
        assertThat(jwt.getClaims()).containsEntry(PersonTokenClaims.SESSION_ID, SESSION_ID);
    }

    @Test
    void decode_issuerNotAccepted_refusedWithoutAskingTheIssuer() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().plus(LIFETIME);
        String token = personToken(key, expiresAt);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(false);

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(token).block(TIMEOUT));

        // verifications
        assertThat(refusal).isNotInstanceOf(TenantTokenExpiredException.class);
        assertThat(refusal.getMessage()).contains("issuer");
        assertThat(issuerRequests).hasValue(0);
    }

    @Test
    void decode_signedWithAKeyTheIssuerDoesNotPublish_refused() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().plus(LIFETIME);
        String token = personToken(foreignKey, expiresAt);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(token).block(TIMEOUT));

        // verifications
        assertThat(refusal).isNotInstanceOf(TenantTokenExpiredException.class);
        assertThat(refusal.getMessage()).contains("signature");
    }

    @Test
    void decode_signingKeyRevoked_refused() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().plus(LIFETIME);
        String token = personToken(key, expiresAt);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);
        revokedKeyRegistry.revoke(KEY_ID);

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(token).block(TIMEOUT));

        // verifications
        assertThat(refusal.getMessage()).contains("revoked signing key");
    }

    @Test
    void decode_tokenWithoutExpiry_refusedAsInvalidNotAsExpired() throws JOSEException {
        // setup
        JWTClaimsSet claims = personClaims().build();
        String token = sign(key, claims);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(token).block(TIMEOUT));

        // verifications
        assertThat(refusal).isNotInstanceOf(TenantTokenExpiredException.class);
        assertThat(refusal.getMessage()).contains("expiry");
    }

    @Test
    void decode_tokenNotValidYet_refusedAsInvalidNotAsExpired() throws JOSEException {
        // setup
        Instant notBefore = Instant.now().plus(PAST_CLOCK_SKEW);
        Instant expiresAt = notBefore.plus(LIFETIME);
        JWTClaimsSet claims = personClaims()
                .notBeforeTime(Date.from(notBefore))
                .expirationTime(Date.from(expiresAt))
                .build();
        String token = sign(key, claims);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(token).block(TIMEOUT));

        // verifications
        assertThat(refusal).isNotInstanceOf(TenantTokenExpiredException.class);
        assertThat(refusal.getMessage()).contains("before");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "not-a-jwt", "a.b.c", UNSIGNED_TOKEN})
    void decode_notASignedToken_refusedWithoutAskingAnyIssuer(String token) {
        // setup
        String candidate = token;

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> decoder.decode(candidate).block(TIMEOUT));

        // verifications
        assertThat(refusal).isNotInstanceOf(TenantTokenExpiredException.class);
        assertThat(refusal.getMessage()).isNotBlank();
        assertThat(issuerRequests).hasValue(0);
    }

    @Test
    void decode_issuerUnreachable_nextTokenAnsweredAtOnceWithoutAskingTheIssuerAgain() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().plus(LIFETIME);
        String token = personToken(key, expiresAt);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);
        issuersDown.add(issuer);
        assertThrows(JwtException.class, () -> decoder.decode(token).block(TIMEOUT));
        int requestsOfTheFirstToken = issuerRequests.get();

        // execution
        JwtException refusal = assertThrows(JwtException.class, () -> decoder.decode(token).block(TIMEOUT));

        // verifications
        assertThat(requestsOfTheFirstToken).isPositive();
        assertThat(issuerRequests).hasValue(requestsOfTheFirstToken);
        assertThat(refusal).isNotInstanceOf(BadJwtException.class);
        assertThat(refusal.getMessage()).isEqualTo("The token's issuer is unreachable: " + issuer);
    }

    @Test
    void decode_issuerUnreachable_oneWarningWithTheIssuerAndTheCauseOnly() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().plus(LIFETIME);
        String token = personToken(key, expiresAt);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);
        issuersDown.add(issuer);

        // execution
        assertThrows(JwtException.class, () -> decoder.decode(token).block(TIMEOUT));
        assertThrows(JwtException.class, () -> decoder.decode(token).block(TIMEOUT));

        // verifications
        assertThat(logAppender.list).singleElement().satisfies(warning -> {
            assertThat(warning.getLevel()).isEqualTo(Level.WARN);
            assertThat(warning.getThrowableProxy()).isNull();
            assertThat(warning.getFormattedMessage())
                    .startsWith("Token issuer " + issuer + " unreachable, not asked again for a while: ")
                    .contains("503 Service Unavailable")
                    .doesNotContain(token);
        });
    }

    @Test
    void decode_issuerBackAfterAnOutage_itsTokensAcceptedOnceTheFailureTimeIsOver() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().plus(LIFETIME);
        String token = personToken(key, expiresAt);
        ReflectionTestUtils.setField(config, "discoveryFailureTtl", Duration.ofMillis(200));
        TenantIssuerTokenDecoder shortMemory = config.tenantIssuerTokenDecoder(issuerUrlProvider, revokedKeyRegistry);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);
        issuersDown.add(issuer);
        assertThrows(JwtException.class, () -> shortMemory.decode(token).block(TIMEOUT));
        issuersDown.clear();

        // execution
        Jwt jwt = await().atMost(TIMEOUT)
                .ignoreExceptions()
                .until(() -> shortMemory.decode(token).block(TIMEOUT), Objects::nonNull);

        // verifications
        assertThat(jwt.getClaims()).containsEntry(PersonTokenClaims.SESSION_ID, SESSION_ID);
    }

    @Test
    void decode_anotherIssuerUnreachable_itsClaimsReturned() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().plus(LIFETIME);
        String token = personToken(key, expiresAt);
        String otherIssuer = serverUrl + "/sas/" + OTHER_TENANT_ID;
        JWTClaimsSet otherClaims = personClaims().issuer(otherIssuer).expirationTime(Date.from(expiresAt)).build();
        String otherToken = sign(key, otherClaims);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);
        when(issuerUrlProvider.accepts(otherIssuer)).thenReturn(true);
        issuersDown.add(otherIssuer);
        assertThrows(JwtException.class, () -> decoder.decode(otherToken).block(TIMEOUT));

        // execution
        Jwt jwt = decoder.decode(token).block(TIMEOUT);

        // verifications
        assertThat(jwt.getClaims()).containsEntry(PersonTokenClaims.SESSION_ID, SESSION_ID);
    }

    @Test
    void decode_afterBadTokensOfTheSameIssuer_itsClaimsReturned() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().plus(LIFETIME);
        String token = personToken(key, expiresAt);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);
        badTokens(expiresAt).forEach(this::assertBadToken);

        // execution
        Jwt jwt = decoder.decode(token).block(TIMEOUT);

        // verifications
        assertThat(jwt.getClaims()).containsEntry(PersonTokenClaims.SESSION_ID, SESSION_ID);
    }

    @Test
    void decode_afterATokenOfAnUnknownKeyWhileTheIssuerIsDown_tokenOfAKnownKeyStillAccepted() throws JOSEException {
        // setup
        Instant expiresAt = Instant.now().plus(LIFETIME);
        String token = personToken(key, expiresAt);
        JWTClaimsSet claims = personClaims().expirationTime(Date.from(expiresAt)).build();
        String tokenOfAnUnknownKey = sign(new RSASSASigner(foreignKey), JWSAlgorithm.RS256, UNKNOWN_KEY_ID, claims);
        when(issuerUrlProvider.accepts(issuer)).thenReturn(true);
        decoder.decode(token).block(TIMEOUT);
        issuersDown.add(issuer);
        assertThrows(IllegalStateException.class, () -> decoder.decode(tokenOfAnUnknownKey).block(TIMEOUT));

        // execution
        Jwt jwt = decoder.decode(token).block(TIMEOUT);

        // verifications
        assertThat(jwt.getClaims()).containsEntry(PersonTokenClaims.SESSION_ID, SESSION_ID);
    }

    private void assertBadToken(String badToken) {
        assertThrows(BadJwtException.class, () -> decoder.decode(badToken).block(TIMEOUT));
    }

    private List<String> badTokens(Instant expiresAt) throws JOSEException {
        ECKey ellipticKey = new ECKeyGenerator(Curve.P_256).keyID(KEY_ID).generate();
        byte[] sharedSecret = new byte[KEY_SIZE / Byte.SIZE];
        Instant longAgo = Instant.now().minus(PAST_CLOCK_SKEW);
        JWTClaimsSet claims = personClaims().expirationTime(Date.from(expiresAt)).build();
        JWTClaimsSet withoutExpiry = personClaims().build();
        String good = sign(key, claims);
        int signatureStart = good.lastIndexOf('.') + 1;
        return List.of(
                sign(foreignKey, claims),
                sign(new RSASSASigner(foreignKey), JWSAlgorithm.RS256, UNKNOWN_KEY_ID, claims),
                sign(new RSASSASigner(foreignKey), JWSAlgorithm.PS512, KEY_ID, claims),
                sign(new ECDSASigner(ellipticKey), JWSAlgorithm.ES256, KEY_ID, claims),
                sign(new MACSigner(sharedSecret), JWSAlgorithm.HS256, KEY_ID, claims),
                good.substring(0, signatureStart) + "c2lnbmF0dXJl",
                personToken(key, longAgo),
                sign(key, withoutExpiry));
    }

    private String personToken(RSAKey signingKey, Instant expiresAt) throws JOSEException {
        JWTClaimsSet claims = personClaims()
                .expirationTime(Date.from(expiresAt))
                .build();
        return sign(signingKey, claims);
    }

    private JWTClaimsSet.Builder personClaims() {
        return new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(ACCOUNT_ID)
                .claim(PersonTokenClaims.TOKEN_USE, PersonTokenClaims.CLIENT_PERSON)
                .claim(PersonTokenClaims.TENANT_ID, TENANT_ID)
                .claim(PersonTokenClaims.MACHINE_ID, MACHINE_ID)
                .claim(PersonTokenClaims.PERSON_ID, PERSON_ID)
                .claim(PersonTokenClaims.SESSION_ID, SESSION_ID);
    }

    private static String sign(RSAKey signingKey, JWTClaimsSet claims) throws JOSEException {
        return sign(new RSASSASigner(signingKey), JWSAlgorithm.RS256, KEY_ID, claims);
    }

    private static String sign(JWSSigner signer, JWSAlgorithm algorithm, String keyId, JWTClaimsSet claims)
            throws JOSEException {
        JWSHeader header = new JWSHeader.Builder(algorithm).keyID(keyId).build();
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(signer);
        return jwt.serialize();
    }

    private void serveIssuer(HttpExchange exchange) throws IOException {
        issuerRequests.incrementAndGet();
        URI requested = exchange.getRequestURI();
        String path = requested.getPath();
        String requestedIssuer = serverUrl + path.replace(DISCOVERY_PATH, "").replace(KEYS_PATH, "");
        if (issuersDown.contains(requestedIssuer)) {
            exchange.sendResponseHeaders(HttpStatus.SERVICE_UNAVAILABLE.value(), NO_BODY);
            exchange.close();
            return;
        }
        if (path.endsWith(DISCOVERY_PATH)) {
            String discovery = "{\"issuer\":\"%s\",\"jwks_uri\":\"%s%s\",\"subject_types_supported\":[\"public\"]}"
                    .formatted(issuer, issuer, KEYS_PATH);
            respond(exchange, discovery);
            return;
        }
        if (path.endsWith(KEYS_PATH)) {
            String keys = new JWKSet(key.toPublicJWK()).toString();
            respond(exchange, keys);
            return;
        }
        exchange.sendResponseHeaders(HttpStatus.NOT_FOUND.value(), NO_BODY);
        exchange.close();
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(HttpStatus.OK.value(), bytes.length);
        try (OutputStream responseBody = exchange.getResponseBody()) {
            responseBody.write(bytes);
        }
    }
}
