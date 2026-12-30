package com.openframe.gateway.security.access;

import com.openframe.core.fleet.FleetEndpointMatcher;
import com.openframe.gateway.security.GatewaySecurityConfig;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessRoleHierarchy;
import com.openframe.security.access.FleetPermissions;
import com.openframe.security.access.HasAccess;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.authorization.AuthorityReactiveAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.authorization.ReactiveAuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Who may call Fleet through the browser proxy, {@code /tools/fleetmdm-server/**}. With the mode {@code off} or
 * {@code shadow}: Admin and Owner, as today ({@code ROLE_ADMIN}). In {@code enforce} Fleet follows the role (design doc
 * #55, comment #204; CU-17tkuw6b737): each call needs the permission {@link FleetPermissions} maps it to, so a
 * Technician with Devices View reads a device's Fleet tabs and a role without Monitoring is refused the Monitoring
 * pages' calls:
 * <ul>
 *   <li>hosts: {@code DEVICES_VIEW} to read, {@code DEVICES_MANAGE} to write;</li>
 *   <li>policies, queries and labels: {@code MONITORING_VIEW} to read, {@code MONITORING_MANAGE} to write.</li>
 * </ul>
 * Manage brings View through {@link AccessRoleHierarchy} (the reactive gateway reads no {@code RoleHierarchy} of its
 * own). A Fleet call {@link FleetPermissions} does not map takes no permission: it stays {@code ROLE_ADMIN}, as the
 * proxy was before roles, so no role below Admin reaches it. The endpoint allowlist ({@code FleetEndpointAllowlist})
 * still decides which endpoints exist at all, in every mode; customer scope plays no part, since Fleet has no customer
 * below the tenant (decision 2).
 * <p>
 * A mapped call must be spelled the same on every form of the path: the raw one, the decoded one ({@code URI.getPath()},
 * which the controller routes the tool on) and the decoded one with dot segments resolved must all name the tool
 * exactly as its key ({@code fleetmdm-server}) and map to the same permission. An encoded or dot-segment spelling
 * ({@code %68osts}, {@code hosts/../policies}) is no mapped call, so it keeps {@code ROLE_ADMIN}.
 * <p>
 * {@code shadow} answers with today's rule and, for a mapped call, resolves the caller's access as enforce would
 * (today's token carries no catalogue permission), bounded by {@link AccessAwareJwtConverter#SHADOW_TIMEOUT}, and logs
 * each caller enforce would answer differently: one today admits that enforce would refuse, and one today refuses that
 * enforce would admit. An unmapped call needs {@code ROLE_ADMIN} in both, which the converter already compares.
 */
@Slf4j
public class FleetToolAccess implements ReactiveAuthorizationManager<AuthorizationContext> {

    /** The browser proxy's Fleet root, as the tool proxy keys the tool. */
    static final String FLEET_TOOL_PREFIX = "/tools/" + FleetEndpointMatcher.FLEET_TOOL_ID;

    private final AccessModes modes;
    /** The resolver shadow compares against; none with the mode off or enforce, where it is never read. */
    private final ReactiveTokenAccess tokenAccess;
    private final RoleHierarchy hierarchy = AccessRoleHierarchy.create();
    private final ReactiveAuthorizationManager<AuthorizationContext> today =
            AuthorityReactiveAuthorizationManager.hasRole(GatewaySecurityConfig.ADMIN);

    /** One mode for every request, with nothing for shadow to compare against (it then logs nothing). */
    public FleetToolAccess(AccessMode mode) {
        this(AccessModes.global(Objects.requireNonNull(mode, "mode")), null);
    }

    /**
     * Each request in its own mode ({@link AccessModes}: the tenant's, else the global one).
     *
     * @param tokenAccess the access resolver, read only in shadow; may be null with the mode off or enforce
     */
    public FleetToolAccess(AccessModes modes, ReactiveTokenAccess tokenAccess) {
        this.modes = Objects.requireNonNull(modes, "modes");
        this.tokenAccess = tokenAccess;
    }

    @Override
    public Mono<AuthorizationResult> authorize(Mono<Authentication> authentication, AuthorizationContext context) {
        AccessMode mode = modes.modeFor(context.getExchange());
        if (mode == AccessMode.OFF) {
            return today.authorize(authentication, context);
        }
        ServerHttpRequest request = context.getExchange().getRequest();
        Optional<String> mapped = permissionOf(request);
        if (mapped.isEmpty()) {
            return today.authorize(authentication, context);
        }
        String permission = mapped.orElseThrow();
        if (mode == AccessMode.SHADOW) {
            return shadow(authentication, context, permission, request);
        }
        return authentication
                .filter(Authentication::isAuthenticated)
                .map(caller -> (AuthorizationResult) new AuthorizationDecision(
                        reaches(caller.getAuthorities(), permission)))
                .defaultIfEmpty(new AuthorizationDecision(false));
    }

    /**
     * The permission a request needs when every form of its path is the same mapped Fleet call; empty for anything
     * else, which then takes today's rule.
     */
    static Optional<String> permissionOf(ServerHttpRequest request) {
        String method = request.getMethod().name();
        String decoded = request.getURI().getPath();
        Optional<String> raw = permissionOf(method, request.getPath().value());
        return everyFormAgrees(method, raw, decoded) ? raw : Optional.empty();
    }

    /**
     * Whether the raw path maps to a permission and the decoded path, with and without its dot segments resolved, maps
     * to the same one: a spelling whose forms disagree must not borrow the relaxed rule.
     */
    private static boolean everyFormAgrees(String method, Optional<String> raw, String decoded) {
        String resolved = decoded == null ? null : StringUtils.cleanPath(decoded);
        return raw.isPresent()
                && raw.equals(permissionOf(method, decoded))
                && raw.equals(permissionOf(method, resolved));
    }

    /** The permission of one form of the path; empty unless it is under the Fleet root and mapped. */
    private static Optional<String> permissionOf(String method, String path) {
        if (path == null || !path.startsWith(FLEET_TOOL_PREFIX + "/")) {
            return Optional.empty();
        }
        return FleetPermissions.permissionFor(method, path.substring(FLEET_TOOL_PREFIX.length()));
    }

    /** Today's answer for a mapped call, with a log line when enforce would answer the caller otherwise. */
    private Mono<AuthorizationResult> shadow(Mono<Authentication> authentication, AuthorizationContext context,
                                             String permission, ServerHttpRequest request) {
        Mono<AuthorizationResult> admin = today.authorize(authentication, context);
        String call = request.getMethod().name() + " " + request.getPath().value();
        return admin.flatMap(decision ->
                logIfEnforceDiffers(authentication, decision.isGranted(), permission, call).thenReturn(decision));
    }

    /**
     * Logs a caller whom enforce would answer otherwise than today: refused for want of {@code permission} although
     * today admits them, or admitted by it although today refuses them. Never changes the answer and never waits
     * longer than the converter's shadow lookup.
     */
    private Mono<Void> logIfEnforceDiffers(Mono<Authentication> authentication, boolean admittedToday,
                                           String permission, String call) {
        return authentication
                .flatMap(caller -> accessOf(caller)
                        .filter(access -> wouldEnforceAdmit(access, permission) != admittedToday)
                        .doOnNext(differs -> logDifference(admittedToday, call, caller.getName(), permission)))
                .then()
                .onErrorResume(failure -> ignoreShadowFailure(call, permission, failure));
    }

    private static void logDifference(boolean admittedToday, String call, String caller, String permission) {
        if (admittedToday) {
            log.warn("Access shadow: would refuse Fleet call {} for {}: no {}", call, caller, permission);
        } else {
            log.warn("Access shadow: would admit Fleet call {} for {}: {}", call, caller, permission);
        }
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

    /** What enforce asks of a mapped Fleet call, read from the resolved access. */
    boolean wouldEnforceAdmit(Access access, String permission) {
        Set<GrantedAuthority> authorities = access.authorities().stream()
                .map(SimpleGrantedAuthority::new)
                .collect(Collectors.toCollection(HashSet::new));
        return reaches(authorities, permission);
    }

    /** Whether {@code authorities} hold {@code permission} directly or through the access role hierarchy. */
    private boolean reaches(Collection<? extends GrantedAuthority> authorities, String permission) {
        return hierarchy.getReachableGrantedAuthorities(authorities).stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(permission::equals);
    }

    /** Logs that the Fleet check could not run, once, and leaves today's answer in place. */
    private static Mono<Void> ignoreShadowFailure(String call, String permission, Throwable failure) {
        log.error("Access shadow: could not check {} for Fleet call {}", permission, call, failure);
        return Mono.empty();
    }
}
