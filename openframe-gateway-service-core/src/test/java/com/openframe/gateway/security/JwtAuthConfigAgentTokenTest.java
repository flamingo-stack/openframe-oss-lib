package com.openframe.gateway.security;

import com.github.benmanes.caffeine.cache.LoadingCache;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.gateway.security.revocation.RevokedKeyRegistry;
import com.openframe.gateway.security.tenant.IssuerUrlProvider;
import com.openframe.security.jwt.AgentTokenIssuers;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtConfig;
import com.openframe.security.jwt.SharedKeyUse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerReactiveAuthenticationManagerResolver;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtAuthConfigAgentTokenTest {

    private static final int KEY_SIZE = 2048;
    private static final String SHARED_ISSUER = "https://auth.example";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final String TENANT_A_ISSUER = "https://auth.example/tenant-a";
    private static final String TENANT_B_ISSUER = "https://auth.example/tenant-b";
    private static final String KEY_ID_A = "key-a";
    private static final String KEY_ID_B = "key-b";
    private static final String SHARED_KEY_ID = "shared-key";
    private static final String SUBJECT = "agent_machine-1";
    private static final String AGENT_ROLE = "ROLE_AGENT";
    private static final GrantedAuthority AGENT_AUTHORITY = new SimpleGrantedAuthority(AGENT_ROLE);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Instant TWO_HOURS_AGO = Instant.now().minusSeconds(7200);
    private static final Instant AN_HOUR_AGO = Instant.now().minusSeconds(3600);
    private static final Instant IN_FIVE_MINUTES = Instant.now().plusSeconds(300);
    private static final RSAKey SHARED_KEY = newKey(SHARED_KEY_ID);
    private static final RSAKey KEY_A = newKey(KEY_ID_A);
    private static final RSAKey KEY_B = newKey(KEY_ID_B);

    @Mock private JwtConfig jwtConfig;
    @Mock private IssuerUrlProvider issuerUrlProvider;
    @Mock private AgentTokenKeys agentTokenKeys;

    private AgentTokenProperties properties;
    private JwtAuthConfig config;

    @BeforeEach
    void setUp() {
        properties = new AgentTokenProperties();
        config = new JwtAuthConfig();
        ReflectionTestUtils.setField(config, "expireAfter", Duration.ofMinutes(30));
        ReflectionTestUtils.setField(config, "refreshAfter", Duration.ofMinutes(10));
        ReflectionTestUtils.setField(config, "maximumSize", 100L);
        ReflectionTestUtils.setField(config, "discoveryConnectTimeout", Duration.ofSeconds(1));
        ReflectionTestUtils.setField(config, "discoveryResponseTimeout", Duration.ofMillis(500));
        ReflectionTestUtils.setField(config, "discoveryFailureTtl", Duration.ofMinutes(1));
        ReflectionTestUtils.setField(config, "discoveryMaxIdleTime", Duration.ofSeconds(60));
        ReflectionTestUtils.setField(config, "discoveryMaxLifeTime", Duration.ofMinutes(5));
    }

    @ParameterizedTest
    @EnumSource(SharedKeyUse.class)
    void authenticate_tokenOfATenantSignedWithThatTenantsKey_authenticated(SharedKeyUse sharedKey) throws JOSEException {
        // setup
        properties.setSharedKey(sharedKey);
        JWK publicKeyOfTenantA = KEY_A.toPublicJWK();
        String token = token(TENANT_A_ISSUER, KEY_A, KEY_ID_A, AN_HOUR_AGO, IN_FIVE_MINUTES);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_A, KEY_ID_A)).thenReturn(Flux.just(publicKeyOfTenantA));
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();

        // execution
        Authentication authentication = authenticate(resolver, token).block(TIMEOUT);

        // verifications
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo(SUBJECT);
        verifyNoInteractions(issuerUrlProvider);
    }

    @Test
    void authenticate_tokenNamesTenantBButIsSignedWithTheKeyOfTenantA_refused() throws JOSEException {
        // setup
        String token = token(TENANT_B_ISSUER, KEY_A, KEY_ID_A, AN_HOUR_AGO, IN_FIVE_MINUTES);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_B, KEY_ID_A)).thenReturn(Flux.empty());
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessage("Failed to validate the token");
        verify(agentTokenKeys, never()).of(TENANT_A, KEY_ID_A);
    }

    @Test
    void authenticate_tokenNamesAKeyOfItsTenantButIsSignedWithAnotherKey_refused() throws JOSEException {
        // setup
        JWK publicKeyOfTenantA = KEY_A.toPublicJWK();
        String token = token(TENANT_A_ISSUER, KEY_B, KEY_ID_A, AN_HOUR_AGO, IN_FIVE_MINUTES);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_A, KEY_ID_A)).thenReturn(Flux.just(publicKeyOfTenantA));
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessage("Failed to validate the token");
    }

    @Test
    void authenticate_tokenOfATenantThatNamesNoKey_refused() throws JOSEException {
        // setup
        String token = token(TENANT_A_ISSUER, KEY_A, null, AN_HOUR_AGO, IN_FIVE_MINUTES);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_A, null)).thenReturn(Flux.empty());
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessage("Failed to validate the token");
    }

    @Test
    void authenticate_expiredTokenOfATenant_refused() throws JOSEException {
        // setup
        JWK publicKeyOfTenantA = KEY_A.toPublicJWK();
        String token = token(TENANT_A_ISSUER, KEY_A, KEY_ID_A, TWO_HOURS_AGO, AN_HOUR_AGO);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_A, KEY_ID_A)).thenReturn(Flux.just(publicKeyOfTenantA));
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessageContaining("Jwt expired at");
    }

    @Test
    void authenticate_keyStoreFails_failurePassedOnAsItIs() throws JOSEException {
        // setup
        IllegalStateException storeDown = new IllegalStateException("store is down");
        String token = token(TENANT_A_ISSUER, KEY_A, KEY_ID_A, AN_HOUR_AGO, IN_FIVE_MINUTES);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_A, KEY_ID_A)).thenReturn(Flux.error(storeDown));
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(failure).hasRootCause(storeDown);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://auth.example/",
            "https://auth.example/tenant-a/more",
            "https://auth.example/tenant a",
            "https://auth.example.other/tenant-a"
    })
    void authenticate_issuerThatOnlyLooksLikeATenantIssuer_refusedWithoutAskingForAKey(String issuer) throws JOSEException {
        // setup
        String token = token(issuer, KEY_A, KEY_ID_A, AN_HOUR_AGO, IN_FIVE_MINUTES);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessageContaining("Invalid issuer");
        verifyNoInteractions(agentTokenKeys);
    }

    @ParameterizedTest
    @EnumSource(value = SharedKeyUse.class, names = {"SIGN", "ACCEPT"})
    void authenticate_sharedKeyTokenWhileTheSharedKeyIsAccepted_authenticated(SharedKeyUse sharedKey) throws Exception {
        // setup
        properties.setSharedKey(sharedKey);
        String token = token(SHARED_ISSUER, SHARED_KEY, null, AN_HOUR_AGO, IN_FIVE_MINUTES);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(jwtConfig.loadPublicKey()).thenReturn(SHARED_KEY.toRSAPublicKey());
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();

        // execution
        Authentication authentication = authenticate(resolver, token).block(TIMEOUT);

        // verifications
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo(SUBJECT);
        verifyNoInteractions(agentTokenKeys);
    }

    @Test
    void authenticate_sharedKeyTokenOnceTheSharedKeyIsRefused_refusedWithoutLoadingTheSharedKey() throws Exception {
        // setup
        properties.setSharedKey(SharedKeyUse.REFUSE);
        String token = token(SHARED_ISSUER, SHARED_KEY, null, AN_HOUR_AGO, IN_FIVE_MINUTES);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessageContaining("Invalid issuer");
        verify(jwtConfig, never()).loadPublicKey();
        verifyNoInteractions(agentTokenKeys);
    }

    @Test
    void authenticate_tenantKeyTokenThatNamesTheSharedIssuer_refused() throws Exception {
        // setup
        String token = token(SHARED_ISSUER, KEY_A, KEY_ID_A, AN_HOUR_AGO, IN_FIVE_MINUTES);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(jwtConfig.loadPublicKey()).thenReturn(SHARED_KEY.toRSAPublicKey());
        JwtIssuerReactiveAuthenticationManagerResolver resolver = resolver();
        Mono<Authentication> authentication = authenticate(resolver, token);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessage("Failed to validate the token");
        verifyNoInteractions(agentTokenKeys);
    }

    @Test
    void authenticate_tokenOfATenant_authoritiesComeFromTheConverterOfTheGateway() throws JOSEException {
        // setup
        ReactiveJwtAuthenticationConverter converter = new ReactiveJwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> Flux.just(AGENT_AUTHORITY));
        JWK publicKeyOfTenantA = KEY_A.toPublicJWK();
        String token = token(TENANT_A_ISSUER, KEY_A, KEY_ID_A, AN_HOUR_AGO, IN_FIVE_MINUTES);
        BearerTokenAuthenticationToken bearer = new BearerTokenAuthenticationToken(token);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_A, KEY_ID_A)).thenReturn(Flux.just(publicKeyOfTenantA));
        ReactiveAuthenticationManager managerOfTenantA = managers(converter).get(TENANT_A_ISSUER);

        // execution
        Authentication authentication = managerOfTenantA.authenticate(bearer).block(TIMEOUT);

        // verifications
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly(AGENT_ROLE);
    }

    @Test
    void authenticate_managerOfATenantGivenATokenThatNamesAnotherTenant_refused() throws JOSEException {
        // setup
        ReactiveJwtAuthenticationConverter converter = new ReactiveJwtAuthenticationConverter();
        JWK publicKeyOfTenantA = KEY_A.toPublicJWK();
        String token = token(TENANT_B_ISSUER, KEY_A, KEY_ID_A, AN_HOUR_AGO, IN_FIVE_MINUTES);
        BearerTokenAuthenticationToken bearer = new BearerTokenAuthenticationToken(token);
        when(jwtConfig.getIssuer()).thenReturn(SHARED_ISSUER);
        when(agentTokenKeys.of(TENANT_A, KEY_ID_A)).thenReturn(Flux.just(publicKeyOfTenantA));
        ReactiveAuthenticationManager managerOfTenantA = managers(converter).get(TENANT_A_ISSUER);
        Mono<Authentication> authentication = managerOfTenantA.authenticate(bearer);

        // execution
        InvalidBearerTokenException refusal = assertThrows(InvalidBearerTokenException.class,
                () -> authentication.block(TIMEOUT));

        // verifications
        assertThat(refusal).hasMessage("The iss claim is not valid");
    }

    private LoadingCache<String, ReactiveAuthenticationManager> managers(ReactiveJwtAuthenticationConverter converter) {
        AgentTokenIssuers agentTokenIssuers = new AgentTokenIssuers(jwtConfig);
        RevokedKeyRegistry revokedKeyRegistry = new RevokedKeyRegistry(Duration.ofHours(1));
        return config.issuerManagersCache(
                converter, jwtConfig, issuerUrlProvider, revokedKeyRegistry, agentTokenIssuers, agentTokenKeys);
    }

    private JwtIssuerReactiveAuthenticationManagerResolver resolver() {
        AgentTokenIssuers agentTokenIssuers = new AgentTokenIssuers(jwtConfig);
        ReactiveJwtAuthenticationConverter converter = new ReactiveJwtAuthenticationConverter();
        RevokedKeyRegistry revokedKeyRegistry = new RevokedKeyRegistry(Duration.ofHours(1));
        LoadingCache<String, ReactiveAuthenticationManager> cache = config.issuerManagersCache(
                converter, jwtConfig, issuerUrlProvider, revokedKeyRegistry, agentTokenIssuers, agentTokenKeys);
        TokenRevocationChecker revocationOff =
                new TokenRevocationChecker(null, null, null, false, Duration.ofSeconds(10), 100L);
        return config.jwtIssuerAuthenticationManagerResolver(
                cache, jwtConfig, issuerUrlProvider, revocationOff, agentTokenIssuers, properties);
    }

    private static Mono<Authentication> authenticate(JwtIssuerReactiveAuthenticationManagerResolver resolver, String token) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/"));
        BearerTokenAuthenticationToken bearer = new BearerTokenAuthenticationToken(token);
        return resolver.resolve(exchange).flatMap(manager -> manager.authenticate(bearer));
    }

    private static String token(String issuer, RSAKey signingKey, String keyId, Instant issuedAt, Instant expiresAt)
            throws JOSEException {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(SUBJECT)
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt))
                .build();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(keyId).build();
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static RSAKey newKey(String keyId) {
        try {
            return new RSAKeyGenerator(KEY_SIZE).keyID(keyId).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
