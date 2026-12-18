package com.openframe.gateway.security.access;

import com.openframe.gateway.security.GatewaySecurityConfig;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.Permissions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.authorization.AuthorityReactiveAuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.authorization.ReactiveAuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

/**
 * Who may open a socket under {@code /ws/tools/**}: Admin and Owner, as today ({@code ROLE_ADMIN}). In
 * {@code enforce}, a MeshCentral session (a relay: remote desktop, terminal or files, whatever its protocol) also
 * needs {@link Permissions#REMOTE_SESSIONS_MANAGE}, so the gate follows the role once roles below Admin exist.
 * {@code shadow} logs who that would refuse; {@code off} is today's rule alone.
 */
@Slf4j
public class MeshCentralSessionAccess implements ReactiveAuthorizationManager<AuthorizationContext> {

    private static final String TOOLS_SOCKET_PREFIX = "/ws/tools/";
    private static final String MESHCENTRAL_TOOL = "meshcentral-server";
    private static final String RELAY_ENDPOINT = "/meshrelay.ashx";

    private final AccessMode mode;
    private final ReactiveAuthorizationManager<AuthorizationContext> today =
            AuthorityReactiveAuthorizationManager.hasRole(GatewaySecurityConfig.ADMIN);
    /** Manage is the top level, so no role hierarchy is needed to read it. */
    private final ReactiveAuthorizationManager<AuthorizationContext> sessions =
            AuthorityReactiveAuthorizationManager.hasAuthority(Permissions.REMOTE_SESSIONS_MANAGE);

    public MeshCentralSessionAccess(AccessMode mode) {
        this.mode = mode;
    }

    @Override
    public Mono<AuthorizationResult> authorize(Mono<Authentication> authentication, AuthorizationContext context) {
        Mono<AuthorizationResult> admin = today.authorize(authentication, context);
        ServerHttpRequest request = context.getExchange().getRequest();
        String path = request.getPath().value();
        if (!isGatedSession(path, request.getURI().getPath())) {
            return admin;
        }
        if (mode == AccessMode.SHADOW) {
            return admin.flatMap(decision -> logWouldRefuse(authentication, context, path).thenReturn(decision));
        }
        return admin.flatMap(decision -> decision.isGranted()
                ? sessions.authorize(authentication, context)
                : Mono.just(decision));
    }

    /**
     * A MeshCentral session with the mode on: the only requests this manager adds anything to. The raw path and the
     * decoded one are both checked: the tool proxy picks the tool and the upstream path from the decoded path
     * ({@code URI.getPath()}), so an encoded spelling such as {@code meshrelay%2Eashx} or {@code %6Deshcentral-server}
     * reaches the relay and must not skip the gate. Dot segments are resolved before the decoded path is matched.
     */
    private boolean isGatedSession(String rawPath, String decodedPath) {
        return mode != AccessMode.OFF
                && (isMeshCentralSession(rawPath) || isMeshCentralSession(decodedOf(decodedPath)));
    }

    /** The decoded path with {@code .} and {@code ..} segments resolved; null stays null. */
    static String decodedOf(String decodedPath) {
        return decodedPath == null ? null : StringUtils.cleanPath(decodedPath);
    }

    /** Logs a caller today's rule admits that the session permission would refuse; never changes the answer. */
    private Mono<Void> logWouldRefuse(Mono<Authentication> authentication, AuthorizationContext context,
                                      String path) {
        return sessions.authorize(authentication, context)
                .filter(decision -> !decision.isGranted())
                .flatMap(refused -> authentication)
                .doOnNext(caller -> log.warn("Access shadow: would refuse MeshCentral session {} for {}: no {}",
                        path, caller.getName(), Permissions.REMOTE_SESSIONS_MANAGE))
                .then()
                .onErrorResume(failure -> ignoreShadowFailure(path, failure));
    }

    /** Logs that the session check could not run, once, and leaves today's answer in place. */
    private static Mono<Void> ignoreShadowFailure(String path, Throwable failure) {
        log.error("Access shadow: could not check {} for MeshCentral session {}", Permissions.REMOTE_SESSIONS_MANAGE,
                path, failure);
        return Mono.empty();
    }

    /**
     * A MeshCentral relay, matched as MeshCentral's own routes match it (any case, a trailing slash); the tool
     * segment ignores case too, so no spelling of the path skips the check.
     */
    static boolean isMeshCentralSession(String path) {
        if (!isToolSocket(path)) {
            return false;
        }
        String rest = path.substring(TOOLS_SOCKET_PREFIX.length());
        return isMeshCentralTool(rest) && endsWithRelay(rest);
    }

    private static boolean isToolSocket(String path) {
        return path != null && path.regionMatches(true, 0, TOOLS_SOCKET_PREFIX, 0, TOOLS_SOCKET_PREFIX.length());
    }

    /** The first segment of what follows {@code /ws/tools/} names MeshCentral. */
    private static boolean isMeshCentralTool(String afterPrefix) {
        int toolEnd = afterPrefix.indexOf('/');
        return toolEnd > 0 && MESHCENTRAL_TOOL.equalsIgnoreCase(afterPrefix.substring(0, toolEnd));
    }

    private static boolean endsWithRelay(String path) {
        String trimmed = StringUtils.trimTrailingCharacter(path, '/');
        int start = trimmed.length() - RELAY_ENDPOINT.length();
        return start >= 0 && trimmed.regionMatches(true, start, RELAY_ENDPOINT, 0, RELAY_ENDPOINT.length());
    }
}
