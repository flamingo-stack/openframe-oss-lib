package com.openframe.gateway.security;

import com.openframe.gateway.security.revocation.RevokedKeyRegistry;
import com.openframe.gateway.security.revocation.RevokedKeyValidator;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.openframe.gateway.security.tenant.IssuerUrlProvider;
import com.openframe.security.jwt.AgentTokenIssuers;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtConfig;
import com.openframe.security.jwt.PersonTokenClaims;
import com.openframe.security.jwt.SharedKeyUse;
import io.netty.channel.ChannelOption;
import io.netty.channel.unix.Errors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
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
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerReactiveAuthenticationManagerResolver;
import org.springframework.security.oauth2.server.resource.authentication.JwtReactiveAuthenticationManager;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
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
import java.time.Clock;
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
            @Qualifier(GatewaySecurityConfig.JWT_CONVERTER) Converter<Jwt, Mono<AbstractAuthenticationToken>> converter,
            JwtConfig jwtConfig,
            IssuerUrlProvider issuerUrlProvider,
            RevokedKeyRegistry revokedKeyRegistry) {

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

    @Bean
    @ConditionalOnProperty(name = "openframe.features.client-sign-in.enabled", havingValue = "true")
    public TenantIssuerTokenDecoder tenantIssuerTokenDecoder(IssuerUrlProvider issuerUrlProvider,
                                                             RevokedKeyRegistry revokedKeyRegistry) {
        WebClient discoveryClient = discoveryWebClient();
        OAuth2TokenValidator<Jwt> strictIssuerValidator = createStrictIssuerValidator(issuerUrlProvider);
        RevokedKeyValidator revokedKeyValidator = new RevokedKeyValidator(revokedKeyRegistry);
        OAuth2TokenValidator<Jwt> validator =
                new DelegatingOAuth2TokenValidator<>(strictIssuerValidator, revokedKeyValidator);
        LoadingCache<String, ReactiveJwtDecoder> issuerDecoders = Caffeine.newBuilder()
                .maximumSize(maximumSize)
                .expireAfterWrite(expireAfter)
                .refreshAfterWrite(refreshAfter)
                .build(issuer -> tenantIssuerDecoder(issuer, discoveryClient, validator));
        Cache<String, Boolean> unreachableIssuers = unreachableIssuers();
        Clock clock = Clock.systemUTC();
        return new TenantIssuerTokenDecoder(issuerUrlProvider, issuerDecoders, unreachableIssuers, clock);
    }

    private static ReactiveJwtDecoder tenantIssuerDecoder(String issuer, WebClient discoveryClient,
                                                          OAuth2TokenValidator<Jwt> validator) {
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withIssuerLocation(issuer)
                .webClient(discoveryClient)
                .build();
        decoder.setJwtValidator(validator);
        return decoder;
    }

    private static ReactiveAuthenticationManager tenantKeyManager(TenantKeyAuthentication tenantKeyAuthentication,
                                                                  TokenRevocationChecker tokenRevocationChecker) {
        return authentication -> tenantKeyAuthentication.authenticate(authentication)
                .flatMap(JwtAuthConfig::refusePersonToken)
                .flatMap(authenticated -> rejectRevoked(authenticated, tokenRevocationChecker));
    }

    private static boolean isAccepted(String issuer,
                                      JwtConfig jwtConfig,
                                      AgentTokenProperties agentTokenProperties,
                                      IssuerUrlProvider issuerUrlProvider) {
        String sharedKeyIssuer = jwtConfig.getIssuer();
        if (issuer.equals(sharedKeyIssuer)) {
            SharedKeyUse sharedKey = agentTokenProperties.getSharedKey();
            return sharedKey.isAccepted();
        }
        return issuerUrlProvider.accepts(issuer);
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
            AgentTokenProperties agentTokenProperties,
            TenantKeyAuthentication tenantKeyAuthentication) {

        ReactiveAuthenticationManager tenantKeyManager = tenantKeyManager(tenantKeyAuthentication, tokenRevocationChecker);
        Cache<String, Boolean> unreachableIssuers = unreachableIssuers();

        return new JwtIssuerReactiveAuthenticationManagerResolver(issuer -> {
            if (agentTokenIssuers.isOfTenant(issuer)) {
                return Mono.just(tenantKeyManager);
            }
            // Empty makes Spring answer 401 "Invalid issuer"; checked first so an untrusted token
            // never reaches the cache or the network.
            boolean accepted = isAccepted(issuer, jwtConfig, agentTokenProperties, issuerUrlProvider);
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
                    .flatMap(JwtAuthConfig::refusePersonToken)
                    .flatMap(authenticated -> rejectRevoked(authenticated, tokenRevocationChecker)));
        });
    }

    private Cache<String, Boolean> unreachableIssuers() {
        return Caffeine.newBuilder()
                .maximumSize(maximumSize)
                .expireAfterWrite(discoveryFailureTtl)
                .build();
    }

    private static Mono<Authentication> refusePersonToken(Authentication authenticated) {
        if (isPersonToken(authenticated)) {
            InvalidBearerTokenException refusal =
                    new InvalidBearerTokenException(PersonTokenClaims.NOT_AN_ACCESS_TOKEN);
            return Mono.error(refusal);
        }
        return Mono.just(authenticated);
    }

    private static boolean isPersonToken(Authentication authenticated) {
        if (!(authenticated instanceof JwtAuthenticationToken token)) {
            return false;
        }
        Jwt jwt = token.getToken();
        return PersonTokenClaims.isPersonToken(jwt);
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
