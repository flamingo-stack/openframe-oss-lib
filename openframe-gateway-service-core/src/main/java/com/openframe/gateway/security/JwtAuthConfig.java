package com.openframe.gateway.security;

import com.openframe.gateway.security.revocation.RevokedKeyRegistry;
import com.openframe.gateway.security.revocation.RevokedKeyValidator;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jwt.SignedJWT;
import com.openframe.gateway.security.tenant.IssuerUrlProvider;
import com.openframe.security.jwt.AgentTokenIssuers;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtConfig;
import com.openframe.security.jwt.SharedKeyUse;
import io.netty.channel.ChannelOption;
import io.netty.channel.unix.Errors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerReactiveAuthenticationManagerResolver;
import org.springframework.security.oauth2.server.resource.authentication.JwtReactiveAuthenticationManager;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.client.PrematureCloseException;
import reactor.netty.resources.ConnectionProvider;
import reactor.util.retry.Retry;

import javax.net.ssl.SSLException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.nio.channels.ClosedChannelException;
import java.time.Duration;

import static org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.success;


/**
 * Per-issuer JWT authentication for the gateway.
 * <p>
 * Nothing here may block a Netty event-loop thread: this gateway can be its own issuer's upstream
 * (the issuer host routes back through the load balancer to this pod), so a blocking discovery call
 * on an event loop can wait on itself and hang the pod for every tenant. Therefore:
 * <ul>
 *   <li>issuers this gateway doesn't accept are rejected before any cache entry or network call;</li>
 *   <li>issuer discovery and JWKS fetches are non-blocking and bounded by timeouts;</li>
 *   <li>an issuer whose discovery/JWKS fails is remembered briefly, so it can't cost an outbound
 *       call on every request.</li>
 * </ul>
 */
@Slf4j
@Configuration
public class JwtAuthConfig {

    @Value("${openframe.security.jwt.cache.expire-after}")
    private Duration expireAfter;

    @Value("${openframe.security.jwt.cache.refresh-after}")
    private Duration refreshAfter;

    @Value("${openframe.security.jwt.cache.maximum-size}")
    private long maximumSize;

    @Value("${openframe.security.jwt.discovery.connect-timeout:3s}")
    private Duration discoveryConnectTimeout;

    @Value("${openframe.security.jwt.discovery.response-timeout:5s}")
    private Duration discoveryResponseTimeout;

    @Value("${openframe.security.jwt.discovery.failure-ttl:30s}")
    private Duration discoveryFailureTtl;

    /** How long a discovery/JWKS connection may sit idle in the pool; must stay well under the load balancer's keep-alive timeout. */
    @Value("${openframe.security.jwt.discovery.max-idle-time:60s}")
    private Duration discoveryMaxIdleTime;

    /** How long a discovery/JWKS connection is reused at most, idle or not. */
    @Value("${openframe.security.jwt.discovery.max-life-time:5m}")
    private Duration discoveryMaxLifeTime;

    @Bean
    public LoadingCache<String, ReactiveAuthenticationManager> issuerManagersCache(
            ReactiveJwtAuthenticationConverter converter,
            JwtConfig jwtConfig,
            IssuerUrlProvider issuerUrlProvider,
            RevokedKeyRegistry revokedKeyRegistry,
            AgentTokenIssuers agentTokenIssuers,
            AgentTokenKeys agentTokenKeys) {

        WebClient discoveryClient = discoveryWebClient();

        // The loader only builds objects; discovery happens lazily and reactively on first decode.
        return Caffeine.newBuilder()
                .maximumSize(maximumSize)
                .expireAfterWrite(expireAfter)
                .refreshAfterWrite(refreshAfter)
                .build(issuer -> {
                    if (issuer.equals(jwtConfig.getIssuer())) {
                        var pub = jwtConfig.loadPublicKey();
                        var dec = NimbusReactiveJwtDecoder.withPublicKey(pub).build();
                        dec.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
                        var m = new JwtReactiveAuthenticationManager(dec);
                        m.setJwtAuthenticationConverter(converter);
                        return m;
                    }
                    if (agentTokenIssuers.isOfTenant(issuer)) {
                        String tenantId = agentTokenIssuers.tenantIdOf(issuer);
                        return tenantKeyManager(issuer, tenantId, agentTokenKeys, converter);
                    }

                    var dec = NimbusReactiveJwtDecoder.withIssuerLocation(issuer)
                            .webClient(discoveryClient)
                            .build();

                    var defaultValidator = JwtValidators.createDefault();
                    var strictIssuerValidator = createStrictIssuerValidator(issuerUrlProvider);
                    dec.setJwtValidator(new DelegatingOAuth2TokenValidator<>(defaultValidator, strictIssuerValidator,
                            new RevokedKeyValidator(revokedKeyRegistry)));

                    var jwtManager = new JwtReactiveAuthenticationManager(dec);
                    jwtManager.setJwtAuthenticationConverter(converter);
                    return jwtManager;
                });
    }

    private static ReactiveAuthenticationManager tenantKeyManager(String issuer,
                                                                  String tenantId,
                                                                  AgentTokenKeys agentTokenKeys,
                                                                  ReactiveJwtAuthenticationConverter converter) {
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder
                .withJwkSource(token -> keysNamedBy(token, tenantId, agentTokenKeys))
                .build();
        OAuth2TokenValidator<Jwt> validator = JwtValidators.createDefaultWithIssuer(issuer);
        decoder.setJwtValidator(validator);
        JwtReactiveAuthenticationManager manager = new JwtReactiveAuthenticationManager(decoder);
        manager.setJwtAuthenticationConverter(converter);
        return manager;
    }

    private static Flux<JWK> keysNamedBy(SignedJWT token, String tenantId, AgentTokenKeys agentTokenKeys) {
        String keyId = token.getHeader().getKeyID();
        return agentTokenKeys.of(tenantId, keyId);
    }

    private static boolean isAccepted(String issuer,
                                      JwtConfig jwtConfig,
                                      AgentTokenProperties agentTokenProperties,
                                      AgentTokenIssuers agentTokenIssuers,
                                      IssuerUrlProvider issuerUrlProvider) {
        String sharedKeyIssuer = jwtConfig.getIssuer();
        if (issuer.equals(sharedKeyIssuer)) {
            SharedKeyUse sharedKey = agentTokenProperties.getSharedKey();
            return sharedKey.isAccepted();
        }
        return agentTokenIssuers.isOfTenant(issuer) || issuerUrlProvider.accepts(issuer);
    }

    /**
     * The client for issuer discovery and JWKS fetches.
     * <p>
     * Issuer URLs are public, so these requests leave the cluster through the external load balancer,
     * which closes a keep-alive connection after it has been idle for a while (610 s by default). The
     * default reactor-netty pool keeps idle connections forever, so the next fetch on such a connection
     * was reset by the peer after the request had been sent, and one reset locked the issuer out for
     * {@link #discoveryFailureTtl}. Hence its own pool that drops connections well before the load
     * balancer does, and one retry on a reset connection (discovery and JWKS are idempotent GETs).
     */
    WebClient discoveryWebClient() {
        ConnectionProvider pool = ConnectionProvider.builder("jwt-discovery")
                .maxIdleTime(discoveryMaxIdleTime)
                .maxLifeTime(discoveryMaxLifeTime)
                .evictInBackground(discoveryMaxIdleTime)
                .build();
        HttpClient httpClient = HttpClient.create(pool)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) discoveryConnectTimeout.toMillis())
                .responseTimeout(discoveryResponseTimeout);
        return WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .filter(retryOnceOnBrokenConnection())
                .build();
    }

    /**
     * Retries a request once when its connection broke under it: reset by the peer or closed before
     * the response. A connect failure or a timeout is not retried, so a dead issuer still fails within
     * the configured timeouts. When the retry breaks too, the original failure propagates unchanged, so
     * the decoder maps it as before.
     */
    static ExchangeFilterFunction retryOnceOnBrokenConnection() {
        return (request, next) -> Mono.defer(() -> next.exchange(request))
                .retryWhen(Retry.max(1)
                        .filter(JwtAuthConfig::isBrokenConnection)
                        .doBeforeRetry(signal -> log.info("Retrying {} {} on a broken connection: {}",
                                request.method(), request.url(), signal.failure().toString()))
                        .onRetryExhaustedThrow((spec, signal) -> signal.failure()));
    }

    /**
     * True when the failure chain shows an established connection that broke: reset by the peer
     * (a native or JDK socket error), or closed before the response. A failure to get a usable
     * connection at all (refused, no route, unknown host, TLS handshake) does not count, nor does any
     * other I/O error: retrying those only delays marking the issuer unreachable.
     */
    static boolean isBrokenConnection(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof ConnectException || t instanceof NoRouteToHostException
                    || t instanceof UnknownHostException || t instanceof SSLException) {
                return false;
            }
            if (t instanceof PrematureCloseException || t instanceof ClosedChannelException
                    || t instanceof Errors.NativeIoException || t instanceof SocketException) {
                return true;
            }
        }
        return false;
    }

    private OAuth2TokenValidator<Jwt> createStrictIssuerValidator(IssuerUrlProvider issuerUrlProvider) {
        return jwt -> {
            String iss = (jwt.getIssuer() != null ? jwt.getIssuer().toString() : null);
            if (issuerUrlProvider.accepts(iss)) {
                return success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "Unexpected issuer", null)
            );
        };
    }

    @Bean
    public JwtIssuerReactiveAuthenticationManagerResolver jwtIssuerAuthenticationManagerResolver(
            LoadingCache<String, ReactiveAuthenticationManager> issuerManagersCache,
            JwtConfig jwtConfig,
            IssuerUrlProvider issuerUrlProvider,
            TokenRevocationChecker tokenRevocationChecker,
            AgentTokenIssuers agentTokenIssuers,
            AgentTokenProperties agentTokenProperties) {

        Cache<String, Boolean> unreachableIssuers = Caffeine.newBuilder()
                .maximumSize(maximumSize)
                .expireAfterWrite(discoveryFailureTtl)
                .build();

        return new JwtIssuerReactiveAuthenticationManagerResolver(issuer -> {
            // Empty makes Spring answer 401 "Invalid issuer"; checked first so an untrusted token
            // never reaches the cache or the network.
            boolean accepted = isAccepted(issuer, jwtConfig, agentTokenProperties, agentTokenIssuers, issuerUrlProvider);
            if (!accepted) {
                return Mono.empty();
            }
            if (unreachableIssuers.getIfPresent(issuer) != null) {
                return Mono.error(new AuthenticationServiceException("JWT issuer is unreachable: " + issuer));
            }
            ReactiveAuthenticationManager manager = issuerManagersCache.get(issuer);
            // JwtReactiveAuthenticationManager maps bad tokens to InvalidBearerTokenException and
            // key-source failures (discovery/JWKS unreachable) to AuthenticationServiceException.
            return Mono.just(authentication -> manager.authenticate(authentication)
                    .doOnError(AuthenticationServiceException.class, e -> {
                        log.warn("JWT issuer {} unreachable, rejecting its tokens for {}: {}",
                                issuer, discoveryFailureTtl, e.getMessage());
                        unreachableIssuers.put(issuer, Boolean.TRUE);
                    })
                    .flatMap(authenticated -> rejectRevoked(authenticated, tokenRevocationChecker)));
        });
    }

    /**
     * A valid signature does not mean the token still counts: its user or device may have been
     * revoked after it was issued (see {@link TokenRevocationChecker}).
     */
    private static Mono<Authentication> rejectRevoked(Authentication authenticated,
                                                      TokenRevocationChecker tokenRevocationChecker) {
        if (authenticated instanceof JwtAuthenticationToken token) {
            return tokenRevocationChecker.verify(token.getToken()).thenReturn(authenticated);
        }
        return Mono.just(authenticated);
    }
}
