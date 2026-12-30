package com.openframe.gateway.security.access;

import com.openframe.gateway.security.GatewaySecurityConfig;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.Permissions;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.authorization.AuthorityReactiveAuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.authorization.ReactiveAuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Who may call the integrated-tools HTTP proxy, {@code /tools/**} (the agent paths under {@code /tools/agent/} are
 * matched before and are not affected). With the mode {@code off} or {@code shadow}: Admin and Owner, as today
 * ({@code ROLE_ADMIN}), on every tool. In {@code enforce} the same, except the MeshCentral calls the remote-session
 * pages make, which also pass on {@link Permissions#REMOTE_SESSIONS_MANAGE} (CU-17tkuw6jdu1).
 * <p>
 * The remote window itself talks to MeshCentral over sockets only ({@code /ws/tools/**}, {@link
 * MeshCentralSessionAccess}); the one HTTP call on those pages is the device status read,
 * {@code GET /tools/meshcentral-server/api/deviceStatus}, which tells the page whether the device is online. That
 * call alone is opened: the proxy calls MeshCentral with the tool's own admin credential, so the rest of MeshCentral's
 * HTTP surface (and every other tool but Fleet, which {@link FleetToolAccess} gates before this) stays
 * {@code ROLE_ADMIN} in every mode, deny-by-default.
 * <p>
 * An opened call must be spelled exactly: the raw path and the decoded one ({@code URI.getPath()}, which the proxy
 * routes on) must both be the endpoint, with the tool segment as the proxy keys it and the endpoint in any case or
 * with a trailing slash, as MeshCentral's routes match. An encoded or dot-segment spelling ({@code %6Deshcentral-server},
 * {@code meshcentral-server/../fleetmdm-server/...}) is never an opened call, so it keeps {@code ROLE_ADMIN}.
 * <p>
 * {@code shadow} logs nothing here: enforce only admits more callers on these paths and refuses no one today's rule
 * admits.
 */
public final class MeshCentralToolAccess implements ReactiveAuthorizationManager<AuthorizationContext> {

    private static final String MESHCENTRAL_TOOL_PREFIX = "/tools/meshcentral-server/";

    /** The MeshCentral HTTP calls the remote-session pages make, by method: endpoint after the tool, lower case. */
    private static final Map<HttpMethod, Set<String>> REMOTE_SESSION_CALLS =
            Map.of(HttpMethod.GET, Set.of("api/devicestatus"));

    private final AccessModes modes;
    private final ReactiveAuthorizationManager<AuthorizationContext> today =
            AuthorityReactiveAuthorizationManager.hasRole(GatewaySecurityConfig.ADMIN);
    private final ReactiveAuthorizationManager<AuthorizationContext> adminOrSessions =
            AuthorityReactiveAuthorizationManager.hasAnyAuthority(
                    AccessAwareJwtConverter.ROLE_PREFIX + GatewaySecurityConfig.ADMIN, Permissions.REMOTE_SESSIONS_MANAGE);

    /** One mode for every request. */
    public MeshCentralToolAccess(AccessMode mode) {
        this(AccessModes.global(Objects.requireNonNull(mode, "mode")));
    }

    /** Each request in its own mode ({@link AccessModes}: the tenant's, else the global one). */
    public MeshCentralToolAccess(AccessModes modes) {
        this.modes = Objects.requireNonNull(modes, "modes");
    }

    @Override
    public Mono<AuthorizationResult> authorize(Mono<Authentication> authentication, AuthorizationContext context) {
        return (opensToRemoteSessions(context.getExchange()) ? adminOrSessions : today).authorize(authentication, context);
    }

    /** A remote-session call in a request whose mode is enforce: the one case that takes the session permission. */
    private boolean opensToRemoteSessions(ServerWebExchange exchange) {
        return modes.modeFor(exchange) == AccessMode.ENFORCE && isRemoteSessionCall(exchange.getRequest());
    }

    /** A MeshCentral call the remote-session pages make, spelled the same raw and decoded. */
    static boolean isRemoteSessionCall(ServerHttpRequest request) {
        Set<String> endpoints = REMOTE_SESSION_CALLS.get(request.getMethod());
        return endpoints != null
                && isCall(request.getPath().value(), endpoints)
                && isCall(request.getURI().getPath(), endpoints);
    }

    private static boolean isCall(String path, Set<String> endpoints) {
        if (path == null || !path.startsWith(MESHCENTRAL_TOOL_PREFIX)) {
            return false;
        }
        String endpoint = path.substring(MESHCENTRAL_TOOL_PREFIX.length());
        return endpoints.contains(StringUtils.trimTrailingCharacter(endpoint, '/').toLowerCase(Locale.ROOT));
    }
}
