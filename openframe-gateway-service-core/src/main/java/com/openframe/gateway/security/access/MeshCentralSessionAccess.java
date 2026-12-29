package com.openframe.gateway.security.access;

import com.openframe.gateway.security.GatewaySecurityConfig;
import com.openframe.security.access.Access;
import com.openframe.gateway.tenant.TenantRoutingHeaders;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.HasAccess;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.Permissions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.authorization.AuthorityReactiveAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.authorization.ReactiveAuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Who may open a socket under {@code /ws/tools/**}. With the mode {@code off} or {@code shadow}: Admin and Owner, as
 * today ({@code ROLE_ADMIN}). In {@code enforce}, MeshCentral's sockets under {@code /ws/tools/meshcentral-server/}
 * follow {@link Permissions#REMOTE_SESSIONS_MANAGE} instead of the legacy role, so every role holding it (Technician
 * and custom roles too, not only Admin and Owner) opens remote sessions (CU-17tkuw6jdu1):
 * <ul>
 *   <li>a session: the relays (desktop, terminal and files over {@code meshrelay.ashx}, {@code sshrelay},
 *   {@code mstscrelay}, {@code devicefile}, {@code ipkvm} and the rest) and any endpoint MeshCentral adds later, since
 *   the list is deny-by-default, needs {@link Permissions#REMOTE_SESSIONS_MANAGE}, whatever the legacy role;</li>
 *   <li>the control channel ({@code control.ashx}): {@code ROLE_ADMIN}, or {@link Permissions#REMOTE_SESSIONS_MANAGE}
 *   while the gateway's control command allowlist ({@code MeshControlCommandProperties}) is enabled and enforcing.
 *   The remote window needs the channel to set a session up and it opens no session itself, but the gateway holds a
 *   MeshCentral site-admin session on it and relays frames verbatim, so below Admin it opens only while every
 *   command outside the product's own is dropped. With the allowlist off or only logging it stays
 *   {@code ROLE_ADMIN}.</li>
 * </ul>
 * Every other tool socket stays {@code ROLE_ADMIN}. Agents connect under {@code /ws/tools/agent/} and are not matched.
 * <p>
 * A person limited to some customers reaches only their devices (CU-17tkuw6jdu2), when the gate has a device lookup
 * ({@link MeshCentralDeviceScope}): a session must name exactly one device in its {@code nodeid} query parameter, and
 * that device must belong to one of the person's customers, else it is refused, a lookup failure included (fail
 * closed). The relay URL alone does not decide which agent answers (MeshCentral pairs the browser's relay with the
 * agent's by the relay id the control channel's {@code msg}/{@code tunnel} command handed that agent), so the control
 * channel is where a device is really chosen: for a limited person this gate leaves a {@link MeshCentralDeviceGuard}
 * on the exchange, and the socket drops every command aimed at a device outside the person's customers. People with
 * every customer (Admin and Owner always) are checked no further, with no lookup. A gate without a device lookup
 * checks no device.
 * <p>
 * The relaxed rules hold only when the raw path, the decoded one and the decoded one with dot segments resolved all
 * name MeshCentral and agree on session or control channel: the tool proxy picks the tool from the decoded path,
 * unresolved, so a spelling that names MeshCentral on one of them and another tool on the next, or a relay on one and
 * the control channel on the next, falls back to the strictest rule (as before:
 * {@code ROLE_ADMIN} and the session permission for anything that looks like a session, else {@code ROLE_ADMIN}).
 * <p>
 * {@code shadow} answers with today's rule and logs whom enforce would refuse: it resolves the caller's access as
 * enforce would (today's token carries no catalogue permission, so it cannot be read from the token), bounded by
 * {@link AccessAwareJwtConverter#SHADOW_TIMEOUT}. Enforce admits more people than today here, so shadow logs only
 * the callers it admits today that enforce would refuse. For a limited person it also logs a session on a device
 * outside their customers, and leaves a guard on the control channel that logs such commands and relays them.
 */
@Slf4j
public class MeshCentralSessionAccess implements ReactiveAuthorizationManager<AuthorizationContext> {

    private static final String TOOLS_SOCKET_PREFIX = "/ws/tools/";
    private static final String MESHCENTRAL_TOOL = "meshcentral-server";
    /** The MeshCentral endpoints that are no session: matched exactly, any case, a trailing slash allowed. */
    private static final Set<String> NOT_A_SESSION = Set.of("control.ashx");
    /** The query parameter a session names its device in, as the remote window and MeshCentral spell it. */
    static final String NODE_ID_PARAM = "nodeid";
    private static final AuthorizationDecision GRANTED = new AuthorizationDecision(true);
    private static final AuthorizationDecision DENIED = new AuthorizationDecision(false);
    /** What a caller without a resolved access may reach in enforce: no customer. */
    private static final CustomerScope NO_CUSTOMER = CustomerScope.of(Set.of());

    private final AccessModes modes;
    /** Whether the control command allowlist drops what it does not allow: the condition for opening control.ashx. */
    private final boolean controlFilterEnforcing;
    private final ReactiveAuthorizationManager<AuthorizationContext> today =
            AuthorityReactiveAuthorizationManager.hasRole(GatewaySecurityConfig.ADMIN);
    /** Manage is the top level, so no role hierarchy is needed to read it. */
    private final ReactiveAuthorizationManager<AuthorizationContext> sessions =
            AuthorityReactiveAuthorizationManager.hasAuthority(Permissions.REMOTE_SESSIONS_MANAGE);
    /** The control channel in enforce: the legacy role or the session permission. */
    private final ReactiveAuthorizationManager<AuthorizationContext> control =
            AuthorityReactiveAuthorizationManager.hasAnyAuthority(
                    AccessAwareJwtConverter.ROLE_PREFIX + GatewaySecurityConfig.ADMIN, Permissions.REMOTE_SESSIONS_MANAGE);

    /** The resolver shadow compares against; none with the mode off or enforce, where it is never read. */
    private final ReactiveTokenAccess tokenAccess;
    /** Which customer a MeshCentral device belongs to; null checks no device. */
    private final MeshCentralDeviceScope devices;

    /** What a MeshCentral socket path is, as far as this gate is concerned. */
    enum Socket {
        /** A relay or any other MeshCentral endpoint that may open a session, on every form of the path. */
        SESSION,
        /** The control channel, on every form of the path. */
        CONTROL,
        /**
         * A session on one form of the path and something else on another (another tool, or the control channel, as
         * {@code control%2Eashx} or {@code meshrelay.ashx/../control.ashx} are): the strictest rule.
         */
        AMBIGUOUS_SESSION,
        /** Not a MeshCentral socket, or one whose spellings disagree on anything but a session: today's rule. */
        OTHER
    }

    /**
     * Off or enforce, or shadow without anything to compare against (it then logs nothing); the control channel
     * counted as unfiltered, so it stays {@code ROLE_ADMIN}.
     */
    public MeshCentralSessionAccess(AccessMode mode) {
        this(mode, null, false);
    }

    /**
     * One mode for every request.
     *
     * @param tokenAccess            the access resolver, read only in shadow; may be null with the mode off or enforce
     * @param controlFilterEnforcing whether the control command allowlist is enabled and enforcing
     */
    public MeshCentralSessionAccess(AccessMode mode, ReactiveTokenAccess tokenAccess, boolean controlFilterEnforcing) {
        this(AccessModes.global(mode), tokenAccess, controlFilterEnforcing);
    }

    /**
     * Each request in its own mode ({@link AccessModes}: the tenant's, else the global one).
     *
     * @param tokenAccess            the access resolver, read only in shadow; may be null with the mode off or enforce
     * @param controlFilterEnforcing whether the control command allowlist is enabled and enforcing
     *                               ({@code openframe.tools.meshcentral.ws.control.enabled} and {@code .enforce})
     */
    public MeshCentralSessionAccess(AccessModes modes, ReactiveTokenAccess tokenAccess, boolean controlFilterEnforcing) {
        this(modes, tokenAccess, controlFilterEnforcing, null);
    }

    /**
     * Each request in its own mode, and a limited person kept to the devices of their customers.
     *
     * @param tokenAccess            the access resolver, read only in shadow; may be null with the mode off or enforce
     * @param controlFilterEnforcing whether the control command allowlist is enabled and enforcing
     * @param devices                which customer a MeshCentral device belongs to; null checks no device
     */
    public MeshCentralSessionAccess(AccessModes modes, ReactiveTokenAccess tokenAccess, boolean controlFilterEnforcing,
                                    MeshCentralDeviceScope devices) {
        this.modes = modes;
        this.tokenAccess = tokenAccess;
        this.controlFilterEnforcing = controlFilterEnforcing;
        this.devices = devices;
    }

    @Override
    public Mono<AuthorizationResult> authorize(Mono<Authentication> authentication, AuthorizationContext context) {
        AccessMode mode = modes.modeFor(context.getExchange());
        if (mode == AccessMode.OFF) {
            return today.authorize(authentication, context);
        }
        ServerHttpRequest request = context.getExchange().getRequest();
        String path = request.getPath().value();
        Socket socket = socketOf(path, request.getURI().getPath());
        if (mode == AccessMode.SHADOW) {
            return shadow(authentication, context, socket, path);
        }
        return switch (socket) {
            case SESSION -> sessions.authorize(authentication, context)
                    .flatMap(decision -> decision.isGranted() ? enforceDevice(authentication, context, path) : Mono.just(decision));
            case CONTROL -> (controlFilterEnforcing ? control : today).authorize(authentication, context)
                    .flatMap(decision -> decision.isGranted()
                            ? authentication.doOnNext(caller -> guardControl(context, AccessMode.ENFORCE, caller,
                                    enforcedScope(caller))).thenReturn(decision)
                            : Mono.just(decision));
            case AMBIGUOUS_SESSION -> today.authorize(authentication, context).flatMap(decision -> decision.isGranted()
                    ? sessions.authorize(authentication, context).flatMap(session -> session.isGranted()
                            ? enforceDevice(authentication, context, path)
                            : Mono.just(session))
                    : Mono.just(decision));
            case OTHER -> today.authorize(authentication, context);
        };
    }

    /**
     * A session the permission admits, kept to the caller's customers: everyone with every customer at once; a limited
     * caller only on a named device of theirs, refused when the lookup fails. A caller without a resolved access
     * counts as limited to no customer.
     */
    private Mono<AuthorizationResult> enforceDevice(Mono<Authentication> authentication, AuthorizationContext context,
                                                    String path) {
        if (devices == null) {
            return Mono.just(GRANTED);
        }
        ServerHttpRequest request = context.getExchange().getRequest();
        return authentication.flatMap(caller -> {
            CustomerScope scope = enforcedScope(caller);
            if (scope.all()) {
                return Mono.just(GRANTED);
            }
            Optional<String> nodeId = MeshCentralDeviceGuard.singleQueryValue(request, NODE_ID_PARAM);
            return deviceInScope(scope, request, nodeId)
                    .onErrorResume(failure -> refuseOnFailure(path, nodeId, caller, failure))
                    .map(inside -> decideDevice(inside, path, nodeId, caller));
        }).cast(AuthorizationResult.class).defaultIfEmpty(DENIED);
    }

    private static AuthorizationDecision decideDevice(boolean inside, String path, Optional<String> nodeId,
                                                      Authentication caller) {
        if (!inside) {
            log.warn("Refused MeshCentral session {} for {}: device {} is not a device of their customers",
                    path, caller.getName(), nodeId.orElse("(none named)"));
        }
        return inside ? GRANTED : DENIED;
    }

    private static Mono<Boolean> refuseOnFailure(String path, Optional<String> nodeId, Authentication caller,
                                                 Throwable failure) {
        log.error("Refused MeshCentral session {} for {}: could not read the customer of device {}",
                path, caller.getName(), nodeId.orElse("(none named)"), failure);
        return Mono.just(false);
    }

    /** Whether the named device belongs to the scope; nothing named, or named ambiguously, is outside. */
    private Mono<Boolean> deviceInScope(CustomerScope scope, ServerHttpRequest request, Optional<String> nodeId) {
        return nodeId
                .map(id -> devices.includes(scope, TenantRoutingHeaders.tenantId(request), id))
                .orElseGet(() -> Mono.just(false));
    }

    /** The customers enforce lets the caller reach: their resolved access's, else none. */
    private static CustomerScope enforcedScope(Authentication caller) {
        return caller instanceof HasAccess withAccess ? withAccess.getAccess().scope() : NO_CUSTOMER;
    }

    /** Leaves the guard for the control socket when the caller is limited and the gate checks devices. */
    private void guardControl(AuthorizationContext context, AccessMode mode, Authentication caller, CustomerScope scope) {
        if (devices == null || scope.all()) {
            return;
        }
        ServerWebExchange exchange = context.getExchange();
        exchange.getAttributes().put(MeshCentralDeviceGuard.ATTRIBUTE, new MeshCentralDeviceGuard(mode, scope,
                caller.getName(), TenantRoutingHeaders.tenantId(exchange.getRequest())));
    }

    /** Today's answer; for a MeshCentral socket today admits, a log line when enforce would refuse the caller. */
    private Mono<AuthorizationResult> shadow(Mono<Authentication> authentication, AuthorizationContext context,
                                             Socket socket, String path) {
        Mono<AuthorizationResult> admin = today.authorize(authentication, context);
        if (socket == Socket.OTHER) {
            return admin;
        }
        return admin.flatMap(decision -> decision.isGranted()
                ? shadowChecks(authentication, context, socket, path).thenReturn(decision)
                : Mono.just(decision));
    }

    /**
     * Classifies a socket path from its raw spelling and its decoded one ({@code URI.getPath()}, which the tool proxy
     * routes on), the decoded one also with {@code .} and {@code ..} resolved. An encoded spelling such as
     * {@code meshrelay%2Eashx} or {@code %6Deshcentral-server} reaches the relay and must not skip the gate, and a
     * spelling whose forms disagree, on the tool or on session against control channel, must not borrow either of
     * MeshCentral's relaxed rules: a relay rule that reaches the control channel would skip the allowlist condition.
     */
    static Socket socketOf(String rawPath, String decodedPath) {
        String[] forms = {rawPath, decodedPath, decodedOf(decodedPath)};
        boolean meshCentralOnEveryForm = true;
        boolean sessionOnEveryForm = true;
        boolean sessionOnAnyForm = false;
        for (String form : forms) {
            boolean session = isMeshCentralSession(form);
            meshCentralOnEveryForm &= isMeshCentralSocket(form);
            sessionOnEveryForm &= session;
            sessionOnAnyForm |= session;
        }
        if (meshCentralOnEveryForm && sessionOnEveryForm) {
            return Socket.SESSION;
        }
        if (sessionOnAnyForm) {
            return Socket.AMBIGUOUS_SESSION;
        }
        return meshCentralOnEveryForm ? Socket.CONTROL : Socket.OTHER;
    }

    /** The decoded path with {@code .} and {@code ..} segments resolved; null stays null. */
    static String decodedOf(String decodedPath) {
        return decodedPath == null ? null : StringUtils.cleanPath(decodedPath);
    }

    /**
     * Logs a caller today's rule admits whom enforce would refuse: on a session, an access without
     * {@link Permissions#REMOTE_SESSIONS_MANAGE}; on the control channel, an access without {@code ADMIN} (Admin and
     * Owner) and, while the command allowlist enforces, without that permission either; then the device checks of a
     * limited person ({@link #shadowDevice}). Never changes the answer; each lookup is bounded by the converter's
     * shadow timeout.
     */
    private Mono<Void> shadowChecks(Mono<Authentication> authentication, AuthorizationContext context, Socket socket,
                                    String path) {
        return authentication
                .flatMap(caller -> accessOf(caller).flatMap(access -> {
                    if (!wouldEnforceAdmit(socket, access, controlFilterEnforcing)) {
                        log.warn("Access shadow: would refuse MeshCentral session {} for {}: no {}",
                                path, caller.getName(), Permissions.REMOTE_SESSIONS_MANAGE);
                    }
                    return shadowDevice(context, socket, path, caller, access.scope());
                }))
                .then()
                .onErrorResume(failure -> ignoreShadowFailure(path, failure));
    }

    /**
     * For a limited person: a session on a device outside their customers is logged, and the control channel gets
     * a guard that logs such commands. Never changes the answer, never waits longer than the shadow lookup, and a
     * failing device lookup is only logged.
     */
    private Mono<Void> shadowDevice(AuthorizationContext context, Socket socket, String path, Authentication caller,
                                    CustomerScope scope) {
        if (devices == null || scope.all()) {
            return Mono.empty();
        }
        if (socket == Socket.CONTROL) {
            guardControl(context, AccessMode.SHADOW, caller, scope);
            return Mono.empty();
        }
        ServerHttpRequest request = context.getExchange().getRequest();
        Optional<String> nodeId = MeshCentralDeviceGuard.singleQueryValue(request, NODE_ID_PARAM);
        return deviceInScope(scope, request, nodeId)
                .timeout(AccessAwareJwtConverter.SHADOW_TIMEOUT)
                .filter(inside -> !inside)
                .doOnNext(outside -> log.warn("Access shadow: would refuse MeshCentral device {} on {} for {}: "
                        + "not a device of their customers", nodeId.orElse("(none named)"), path, caller.getName()))
                .then()
                .onErrorResume(failure -> {
                    log.error("Access shadow: could not check the customer of MeshCentral device {} on {} for {}",
                            nodeId.orElse("(none named)"), path, caller.getName(), failure);
                    return Mono.empty();
                });
    }

    /** The caller's access as enforce would see it; empty when there is nothing to resolve it with. */
    private Mono<Access> accessOf(Authentication caller) {
        if (caller instanceof HasAccess withAccess) {
            return Mono.just(withAccess.getAccess());
        }
        if (tokenAccess == null || !(caller instanceof JwtAuthenticationToken token)) {
            return Mono.empty();
        }
        return tokenAccess.resolve(token.getToken()).timeout(AccessAwareJwtConverter.SHADOW_TIMEOUT);
    }

    /** What enforce asks of a MeshCentral socket, read from the resolved access. */
    static boolean wouldEnforceAdmit(Socket socket, Access access, boolean controlFilterEnforcing) {
        boolean sessions = access.authorities().contains(Permissions.REMOTE_SESSIONS_MANAGE);
        boolean admin = LegacyRoles.of(access).contains(LegacyRoles.ADMIN);
        return switch (socket) {
            case SESSION -> sessions;
            case CONTROL -> admin || (controlFilterEnforcing && sessions);
            case AMBIGUOUS_SESSION -> sessions && admin;
            case OTHER -> admin;
        };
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
        if (!isMeshCentralSocket(path)) {
            return false;
        }
        String rest = path.substring(TOOLS_SOCKET_PREFIX.length());
        return !isNotASession(rest.substring(rest.indexOf('/') + 1));
    }

    /** A socket under {@code /ws/tools/} whose tool segment, any case, names MeshCentral. */
    static boolean isMeshCentralSocket(String path) {
        return isToolSocket(path) && isMeshCentralTool(path.substring(TOOLS_SOCKET_PREFIX.length()));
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
