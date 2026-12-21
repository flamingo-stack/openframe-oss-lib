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

import java.util.Locale;
import java.util.Set;

/**
 * Who may open a socket under {@code /ws/tools/**}: Admin and Owner, as today ({@code ROLE_ADMIN}). In
 * {@code enforce}, every MeshCentral socket under {@code /ws/tools/meshcentral-server/} also needs
 * {@link Permissions#REMOTE_SESSIONS_MANAGE}: the relays (desktop, terminal and files over {@code meshrelay.ashx},
 * {@code sshrelay}, {@code mstscrelay}, {@code devicefile}, {@code ipkvm} and the rest) and any endpoint MeshCentral
 * adds later, since the list is deny-by-default. The one exception is the control channel ({@code control.ashx}): it
 * opens no session itself (a session needs one of the gated relays), the gateway already bounds its commands
 * ({@code MeshControlCommandProperties}), and device actions such as reboot use it. Agents connect under
 * {@code /ws/tools/agent/} and are not matched. {@code shadow} logs who the permission would refuse; {@code off} is
 * today's rule alone.
 */
@Slf4j
public class MeshCentralSessionAccess implements ReactiveAuthorizationManager<AuthorizationContext> {

    private static final String TOOLS_SOCKET_PREFIX = "/ws/tools/";
    private static final String MESHCENTRAL_TOOL = "meshcentral-server";
    /** The MeshCentral endpoints that are no session: matched exactly, any case, a trailing slash allowed. */
    private static final Set<String> NOT_A_SESSION = Set.of("control.ashx");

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
     * Any MeshCentral socket but the ones known to open no session, matched as MeshCentral's own routes match (any
     * case, a trailing slash); the tool segment ignores case too, so no spelling of the path skips the check.
     */
    static boolean isMeshCentralSession(String path) {
        if (!isToolSocket(path)) {
            return false;
        }
        String rest = path.substring(TOOLS_SOCKET_PREFIX.length());
        return isMeshCentralTool(rest) && !isNotASession(rest.substring(rest.indexOf('/') + 1));
    }

    private static boolean isToolSocket(String path) {
        return path != null && path.regionMatches(true, 0, TOOLS_SOCKET_PREFIX, 0, TOOLS_SOCKET_PREFIX.length());
    }

    /** The first segment of what follows {@code /ws/tools/} names MeshCentral. */
    private static boolean isMeshCentralTool(String afterPrefix) {
        int toolEnd = afterPrefix.indexOf('/');
        return toolEnd > 0 && MESHCENTRAL_TOOL.equalsIgnoreCase(afterPrefix.substring(0, toolEnd));
    }

    /** Whether the endpoint after the tool segment is one that opens no session. */
    private static boolean isNotASession(String endpoint) {
        String trimmed = StringUtils.trimTrailingCharacter(endpoint, '/').toLowerCase(Locale.ROOT);
        return NOT_A_SESSION.contains(trimmed);
    }
}
