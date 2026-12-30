package com.openframe.gateway.security;

import com.nimbusds.jwt.JWTParser;
import com.openframe.gateway.audit.GatewayAudit;
import com.openframe.gateway.config.ws.WebSocketServiceSecurityDecorator;
import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.openframe.security.access.AccessUnavailableException;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.server.resource.web.server.BearerTokenServerAuthenticationEntryPoint;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Delegates 401 handling to the standard bearer-token entry point, but first makes WebSocket upgrade
 * rejections OBSERVABLE. Without this, an agent presenting an expired JWT is rejected silently
 * (Spring Security 401, nothing in gateway logs, no session ever opens) — from the outside the fleet
 * just "goes offline" one machine at a time as token rotation breaks, and the only evidence is on the
 * endpoints. A DEBUG log line (path + sub + why) plus the
 * {@code openframe.tenant.gateway.websocket.upgrade.rejected{tool,reason}} counter make that failure
 * mode visible on the gateway within one scrape interval.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WsAwareAuthenticationEntryPoint implements ServerAuthenticationEntryPoint {

    /** Seconds a client waits before it retries after a 503. */
    static final String RETRY_AFTER_SECONDS = "5";

    private static final String INVALID_TOKEN = "invalid_token";
    private static final String BEARER_PREFIX = "Bearer ";

    private final GatewayTrafficMetrics gatewayTrafficMetrics;
    private final GatewayAudit gatewayAudit;
    private final ServerAuthenticationEntryPoint delegate = new BearerTokenServerAuthenticationEntryPoint();

    @Override
    public Mono<Void> commence(ServerWebExchange exchange, AuthenticationException ex) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().value();
        String rawToken = rawToken(request);
        String reason = classify(rawToken, ex);

        if (isWebSocketUpgrade(request)) {
            gatewayTrafficMetrics.recordUpgradeRejected(WebSocketServiceSecurityDecorator.toolFromPath(path), reason);
            log.debug("WS upgrade REJECTED path={} sub={} reason={} : {}",
                    path, subOf(rawToken), reason, ex.getMessage());
        } else {
            log.debug("Request rejected (401) path={} : {}", path, ex.getMessage());
        }
        if (ex instanceof AccessUnavailableException) {
            return unavailable(exchange);
        }
        Mono<Void> rejected = delegate.commence(exchange, ex);
        if (ex instanceof VerifiedTokenRefusal refusal) {
            return gatewayAudit.recordVerifiedTokenRefused(request, refusal).then(rejected);
        }
        if (!INVALID_TOKEN.equals(reason)) {
            return rejected;
        }
        String failedCheck = NestedExceptionUtils.getMostSpecificCause(ex).getMessage();
        return gatewayAudit.recordInvalidTokenRefused(request, rawToken, failedCheck).then(rejected);
    }

    /** The access store did not answer: 503 with {@code Retry-After}, never a 401 that signs the person out. */
    private static Mono<Void> unavailable(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
        exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS);
        return exchange.getResponse().setComplete();
    }

    private static boolean isWebSocketUpgrade(ServerHttpRequest request) {
        String upgrade = request.getHeaders().getFirst(HttpHeaders.UPGRADE);
        return (upgrade != null && upgrade.equalsIgnoreCase("websocket"))
                || request.getPath().value().startsWith("/ws/");
    }

    /** Low-cardinality reason tag: expired_token / invalid_token / missing_token / access_unavailable. */
    private static String classify(String rawToken, AuthenticationException ex) {
        if (rawToken == null) {
            return "missing_token";
        }
        if (ex instanceof AccessUnavailableException) {
            return "access_unavailable";
        }
        boolean signatureChecked = ex.getCause() instanceof JwtValidationException;
        return signatureChecked && ex.getMessage().contains("expired") ? "expired_token" : INVALID_TOKEN;
    }

    /** JWT {@code sub} parsed WITHOUT signature verification — authentication already failed here, so the
     *  raw token is the only available source; logging/correlation only. */
    private static String subOf(String rawToken) {
        if (rawToken == null) {
            return "-";
        }
        try {
            String sub = JWTParser.parse(rawToken).getJWTClaimsSet().getSubject();
            return sub == null ? "-" : sub;
        } catch (Exception e) {
            return "-";
        }
    }

    private static String rawToken(ServerHttpRequest request) {
        String auth = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        return StringUtils.startsWithIgnoreCase(auth, BEARER_PREFIX) ? auth.substring(BEARER_PREFIX.length()) : null;
    }
}
