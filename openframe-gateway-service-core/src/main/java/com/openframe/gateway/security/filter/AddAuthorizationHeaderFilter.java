package com.openframe.gateway.security.filter;

import com.openframe.security.cookie.CookieService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.stream.Stream;

import static com.openframe.gateway.config.ws.WebSocketGatewayConfig.NATS_API_WS_ENDPOINT_PATH;
import static com.openframe.gateway.config.ws.WebSocketGatewayConfig.NATS_WS_ENDPOINT_PATH;
import static com.openframe.gateway.security.PathConstants.*;
import static com.openframe.security.oauth.SecurityConstants.ACCESS_TOKEN_HEADER;
import static com.openframe.security.oauth.SecurityConstants.AUTHORIZATION_QUERY_PARAM;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.util.StringUtils.hasText;

/**
 * Pre-auth filter that ensures an Authorization header is present by resolving the
 * bearer token from multiple sources (cookie, custom header, query param) and adding
 * it to the request if missing. This allows the resource server to authenticate using
 * the standard Authorization header while supporting our multi-source token strategy.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AddAuthorizationHeaderFilter implements WebFilter {

    private final CookieService cookieService;
    private static final String CHAT_ENDPOINT_PATH = "/chat";
    private static final String INTERNAL_AUTH_PROBE = "/internal/authz/probe";
    private static final List<PathPattern> PUBLIC_API_PATHS = Stream.of(INSTALLER_FILE_PATH, INSTALLER_FILE_INFO_PATH)
            .map(PathPatternParser.defaultInstance::parse)
            .toList();

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().value();
        if (!isPrivatePath(path)) {
            return chain.filter(exchange);
        }
        String existingAuth = request.getHeaders().getFirst(AUTHORIZATION);
        if (hasText(existingAuth)) {
            return chain.filter(exchange);
        }

        String token = resolveBearerToken(exchange);
        if (hasText(token)) {
            ServerHttpRequest mutated = request.mutate()
                    .header(AUTHORIZATION, "Bearer " + token)
                    .build();
            return chain.filter(exchange.mutate().request(mutated).build());
        }

        return chain.filter(exchange);
    }

    private boolean isPrivatePath(String path) {
        boolean clientPrivate = path.startsWith(CLIENTS_PREFIX + "/")
                && !(
                path.startsWith(CLIENTS_PREFIX + "/metrics/")
                        || path.equals(CLIENTS_PREFIX + "/api/agents/register")
                        || path.equals(CLIENTS_PREFIX + "/api/agents/register/check")
                        || path.equals(CLIENTS_PREFIX + "/api/agents/reinstall")
                        || path.equals(CLIENTS_PREFIX + "/api/agents/uninstall")
                        || path.equals(CLIENTS_PREFIX + "/api/installer/ticket")
                        || path.equals(CLIENTS_PREFIX + "/api/release-version")
                        || path.equals(CLIENTS_PREFIX + "/oauth/token")
        );

        return isPrivateApiPath(path)
                || path.startsWith(TOOLS_PREFIX + "/")
                || path.startsWith(WS_TOOLS_PREFIX + "/")
                || path.startsWith(NATS_WS_ENDPOINT_PATH)
                || path.startsWith(NATS_API_WS_ENDPOINT_PATH)
                || path.startsWith(CHAT_ENDPOINT_PATH + "/")
                || path.startsWith(CONTENT_PREFIX + "/")
                || path.startsWith(INTERNAL_AUTH_PROBE)
                || clientPrivate;
    }

    private static boolean isPrivateApiPath(String path) {
        return path.startsWith(API_PREFIX + "/") && !isPublicApiPath(path);
    }

    private static boolean isPublicApiPath(String path) {
        PathContainer pathContainer = PathContainer.parsePath(path);
        return PUBLIC_API_PATHS.stream().anyMatch(pattern -> pattern.matches(pathContainer));
    }

    private String resolveBearerToken(ServerWebExchange exchange) {
        ServerHttpRequest request = exchange.getRequest();

        String fromCookie = cookieService.getAccessTokenFromCookies(exchange);
        if (hasText(fromCookie)) {
            log.debug("Using bearer token from access_token cookie");
            return fromCookie;
        }


        String fromHeaderAlt = request.getHeaders().getFirst(ACCESS_TOKEN_HEADER);
        if (hasText(fromHeaderAlt)) {
            log.debug("Using bearer token from Access-Token header");
            return fromHeaderAlt;
        }

        String fromQuery = request.getQueryParams().getFirst(AUTHORIZATION_QUERY_PARAM);
        if (hasText(fromQuery)) {
            log.debug("Using bearer token from authorization query param");
            return fromQuery;
        }

        return null;
    }
}


