package com.openframe.gateway.security;

import com.github.benmanes.caffeine.cache.LoadingCache;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.gateway.security.revocation.RevokedKeyRegistry;
import com.openframe.gateway.security.tenant.IssuerUrlProvider;
import com.openframe.security.jwt.AgentTokenIssuers;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtConfig;
import com.openframe.security.jwt.PersonTokenClaims;
import com.openframe.security.jwt.SharedKeyUse;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerReactiveAuthenticationManagerResolver;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtAuthConfigPersonTokenTest {

    private static final int KEY_SIZE = 2048;
    private static final String SHARED_ISSUER = "https://auth.example";
    private static final String TENANT_ID = "tenant-a";
    private static final String AGENT_ISSUER_OF_TENANT = "https://auth.example/tenant-a";
    private static final String TENANT_KEY_ID = "tenant-key";
    private static final String AGENT_KEY_ID = "agent-key";
    private static final String SUBJECT = "account-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String SERVICE_TOKEN_USE = "internal-service";
    private static final String NOT_AN_ACCESS_TOKEN = "A person token is not an access token";
    private static final String DISCOVERY_PATH = "/.well-known/openid-configuration";
    private static final String KEYS_PATH = "/jwks";
    private static final long NO_BODY = -1;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Duration LIFETIME = Duration.ofSeconds(300);

    @Mock private JwtConfig jwtConfig;
    @Mock private IssuerUrlProvider issuerUrlProvider;
    @Mock private AgentTokenKeys agentTokenKeys;

    private HttpServer server;
    private ExecutorService serverThreads;
    private String tenantIssuer;
    private RSAKey tenantKey;
    private RSAKey agentKey;
    private RSAKey sharedKey;
    private AgentTokenProperties agentTokenProperties;
    private JwtAuthConfig config;

    @BeforeEach
    void setUp() throws IOException, JOSEException {
        tenantKey = new RSAKeyGenerator(KEY_SIZE).keyID(TENANT_KEY_ID).generate();
        agentKey = new RSAKeyGenerator(KEY_SIZE).keyID(AGENT_KEY_ID).generate();
        sharedKey = new RSAKeyGenerator(KEY_SIZE).generate();
        serverThreads = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(serverThreads);
        server.createContext("/", this::serveIssuer);
        server.start();
        tenantIssuer = "http://127.0.0.1:" + server.getAddress().getPort() + "/sas/" + TENANT_ID;
        agentTokenProperties = new AgentTokenProperties();

        config = new JwtAuthConfig();
        ReflectionTestUtils.setField(config, "expireAfter", Duration.ofMinutes(30));
        ReflectionTestUtils.setField(config, "refreshAfter", Duration.ofMinutes(10));
        ReflectionTestUtils.setField(config, "maximumSize", 100L);
        ReflectionTestUtils.setField(config, "discoveryConnectTimeout", Duration.ofSeconds(1));
        ReflectionTestUtils.setField(config, "discoveryResponseTimeout", Duration.ofSeconds(2));
        ReflectionTestUtils.setField(config, "discoveryFailureTtl", Duration.ofMinutes(1));
        ReflectionTestUtils.setField(config, "discoveryMaxIdleTime", Duration.ofSeconds(60));
        ReflectionTestUtils.setField(config, "discoveryMaxLifeTime", Duration.ofMinutes(5));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        serverThreads.shutdownNow();
    }

    @Test
    void authenticate_personTokenAsBearerOfADiscoveredTenantIssuer_refusedAsBadToken() throws JOSEException {
        // setup
        JWTClaimsSet claims = personClaims(tenantIssuer);
        String token = sign(tenantKey, TENANT_KEY_ID, claims);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(issuerUrlProvider.accepts(tenantIssuer)).thenReturn(true);
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal.getMessage()).isEqualTo(NOT_AN_ACCESS_TOKEN);
    }

    @Test
    void authenticate_personTokenAsBearerSignedWithATenantsAgentKey_refusedAsBadToken() throws JOSEException {
        // setup
        JWK publishedAgentKey = agentKey.toPublicJWK();
        JWTClaimsSet claims = personClaims(AGENT_ISSUER_OF_TENANT);
        String token = sign(agentKey, AGENT_KEY_ID, claims);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_ID, AGENT_KEY_ID)).thenReturn(Flux.just(publishedAgentKey));
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal.getMessage()).isEqualTo(NOT_AN_ACCESS_TOKEN);
    }

    @Test
    void authenticate_personTokenAsBearerSignedWithTheSharedKey_refusedAsBadToken() throws Exception {
        // setup
        agentTokenProperties.setSharedKey(SharedKeyUse.ACCEPT);
        JWTClaimsSet claims = personClaims(SHARED_ISSUER);
        String token = sign(sharedKey, null, claims);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(jwtConfig.loadPublicKey()).thenReturn(sharedKey.toRSAPublicKey());
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal.getMessage()).isEqualTo(NOT_AN_ACCESS_TOKEN);
    }

    @Test
    void authenticate_serviceTokenOfADiscoveredTenantIssuer_authenticatedAsToday() throws JOSEException {
        // setup
        JWTClaimsSet claims = baseClaims(tenantIssuer)
                .claim(PersonTokenClaims.TOKEN_USE, SERVICE_TOKEN_USE)
                .claim(PersonTokenClaims.TENANT_ID, TENANT_ID)
                .build();
        String token = sign(tenantKey, TENANT_KEY_ID, claims);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(issuerUrlProvider.accepts(tenantIssuer)).thenReturn(true);
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();

        // execution
        Authentication authentication = authenticate(resolver, token).block(TIMEOUT);

        // verifications
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo(SUBJECT);
    }

    @Test
    void authenticate_deviceTokenSignedWithATenantsAgentKey_authenticatedAsToday() throws JOSEException {
        // setup
        JWK publishedAgentKey = agentKey.toPublicJWK();
        JWTClaimsSet claims = baseClaims(AGENT_ISSUER_OF_TENANT)
                .claim(PersonTokenClaims.MACHINE_ID, MACHINE_ID)
                .claim("roles", List.of("AGENT"))
                .build();
        String token = sign(agentKey, AGENT_KEY_ID, claims);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_ID, AGENT_KEY_ID)).thenReturn(Flux.just(publishedAgentKey));
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();

        // execution
        Authentication authentication = authenticate(resolver, token).block(TIMEOUT);

        // verifications
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo(SUBJECT);
    }

    private JwtIssuerReactiveAuthenticationManagerResolver resolver() {
        AgentTokenIssuers agentTokenIssuers = new AgentTokenIssuers(jwtConfig);
        ReactiveJwtAuthenticationConverter converter = new ReactiveJwtAuthenticationConverter();
        RevokedKeyRegistry revokedKeyRegistry = new RevokedKeyRegistry(Duration.ofHours(1));
        LoadingCache<String, ReactiveAuthenticationManager> issuerManagers =
                config.issuerManagersCache(converter, jwtConfig, issuerUrlProvider, revokedKeyRegistry);
        TenantKeyAuthentication tenantKeyAuthentication =
                new TenantKeyAuthentication(agentTokenIssuers, agentTokenKeys, converter);
        TokenRevocationChecker revocationOff =
                new TokenRevocationChecker(null, null, null, false, Duration.ofSeconds(10), 100L);
        return config.jwtIssuerAuthenticationManagerResolver(
                issuerManagers, jwtConfig, issuerUrlProvider, revocationOff, agentTokenIssuers, agentTokenProperties,
                tenantKeyAuthentication);
    }

    private static Mono<Authentication> authenticate(JwtIssuerReactiveAuthenticationManagerResolver resolver,
                                                     String token) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/"));
        BearerTokenAuthenticationToken bearer = new BearerTokenAuthenticationToken(token);
        return resolver.resolve(exchange).flatMap(manager -> manager.authenticate(bearer));
    }

    private static JWTClaimsSet personClaims(String issuer) {
        return baseClaims(issuer)
                .claim(PersonTokenClaims.TOKEN_USE, PersonTokenClaims.CLIENT_PERSON)
                .claim(PersonTokenClaims.TENANT_ID, TENANT_ID)
                .claim(PersonTokenClaims.MACHINE_ID, MACHINE_ID)
                .claim(PersonTokenClaims.PERSON_ID, "profile-1")
                .claim(PersonTokenClaims.SESSION_ID, "session-1")
                .build();
    }

    private static JWTClaimsSet.Builder baseClaims(String issuer) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(LIFETIME);
        return new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(SUBJECT)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt));
    }

    private static String sign(RSAKey signingKey, String keyId, JWTClaimsSet claims) throws JOSEException {
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(keyId).build();
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private void serveIssuer(HttpExchange exchange) throws IOException {
        URI requested = exchange.getRequestURI();
        String path = requested.getPath();
        if (path.endsWith(DISCOVERY_PATH)) {
            String discovery = "{\"issuer\":\"%s\",\"jwks_uri\":\"%s%s\",\"subject_types_supported\":[\"public\"]}"
                    .formatted(tenantIssuer, tenantIssuer, KEYS_PATH);
            respond(exchange, discovery);
            return;
        }
        if (path.endsWith(KEYS_PATH)) {
            String keys = new JWKSet(tenantKey.toPublicJWK()).toString();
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
