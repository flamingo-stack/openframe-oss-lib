package com.openframe.gateway.security.access;

import com.openframe.gateway.security.GatewaySecurityConfig;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.PrincipalType;
import org.springframework.security.authorization.AuthorityReactiveAuthorizationManager;
import org.springframework.security.authorization.ReactiveAuthorizationManager;
import org.springframework.security.web.server.authorization.AuthorizationContext;

import java.util.Objects;

/**
 * Who passes the gateway on the console's service paths ({@code /api/**}, {@code /chat/**}, {@code /content/**}) and
 * on NATS ({@code /ws/nats}, {@code /ws/nats-api}).
 * <ul>
 *   <li>{@code off} and {@code shadow}: today's rule, the very same managers {@code hasRole} and {@code hasAnyRole}
 *   build ({@code ROLE_ADMIN}, plus {@code ROLE_AGENT} where a device is let in).</li>
 *   <li>{@code enforce}: every person ({@code STAFF}, which the resolved access grants Owner, Admin, Technician,
 *   Read-only and custom roles alike), plus a device where one is let in today. The services behind the gateway
 *   check the permission of each operation, so the gateway no longer stands in for them with {@code ROLE_ADMIN}.</li>
 *   <li>NATS in {@code enforce}: every person only while the NATS subject filter is enabled and enforcing, so a person
 *   below Admin is held to the user policy ({@code user.<own id>.*}, inboxes, the product's chat rules) and never
 *   relayed to the shared NATS user unchecked. A filter that only observes relays what it would refuse, so with it
 *   observing or off NATS stays Admin and devices, as today.</li>
 * </ul>
 * {@code shadow} logs nothing here: on these paths {@code enforce} only admits people below Admin, whom today's rule
 * refuses because their token carries no {@code ADMIN}, and never refuses anyone today's rule admits. A token whose
 * {@code roles} claim disagrees with the resolved access is already logged by {@link AccessAwareJwtConverter}.
 * Devices, API keys ({@code /external-api}, checked by their own filter) and the tool paths are not affected.
 */
public final class StaffRouteAccess {

    /** The authority every person holds once resolved; never in a token converted with the mode off. */
    static final String STAFF = PrincipalType.STAFF.authority();

    private static final String ROLE_AGENT = AccessAwareJwtConverter.ROLE_PREFIX + GatewaySecurityConfig.AGENT;
    private static final String ROLE_ADMIN = AccessAwareJwtConverter.ROLE_PREFIX + GatewaySecurityConfig.ADMIN;

    private final ReactiveAuthorizationManager<AuthorizationContext> staff;
    private final ReactiveAuthorizationManager<AuthorizationContext> staffOrDevice;
    private final ReactiveAuthorizationManager<AuthorizationContext> nats;

    /**
     * @param natsSubjectFilterEnforcing whether the NATS subject filter vets every session and refuses what its policy
     *                                   does not allow ({@code openframe.gateway.websocket.nats-subject-filter.enabled}
     *                                   and {@code .enforce} both true)
     */
    public StaffRouteAccess(AccessMode mode, boolean natsSubjectFilterEnforcing) {
        Objects.requireNonNull(mode, "mode");
        ReactiveAuthorizationManager<AuthorizationContext> today =
                AuthorityReactiveAuthorizationManager.hasAnyRole(GatewaySecurityConfig.AGENT, GatewaySecurityConfig.ADMIN);
        if (mode == AccessMode.ENFORCE) {
            this.staff = AuthorityReactiveAuthorizationManager.hasAuthority(STAFF);
            this.staffOrDevice = AuthorityReactiveAuthorizationManager.hasAnyAuthority(STAFF, ROLE_AGENT);
            this.nats = natsSubjectFilterEnforcing
                    ? staffOrDevice
                    : AuthorityReactiveAuthorizationManager.hasAnyAuthority(ROLE_AGENT, ROLE_ADMIN);
        } else {
            this.staff = AuthorityReactiveAuthorizationManager.hasRole(GatewaySecurityConfig.ADMIN);
            this.staffOrDevice = today;
            this.nats = today;
        }
    }

    /** {@code /api/**}: Admin and Owner today; every person in enforce. */
    public ReactiveAuthorizationManager<AuthorizationContext> staff() {
        return staff;
    }

    /** {@code /chat/**} and {@code /content/**}: Admin, Owner and devices today; every person and devices in enforce. */
    public ReactiveAuthorizationManager<AuthorizationContext> staffOrDevice() {
        return staffOrDevice;
    }

    /**
     * {@code /ws/nats} and {@code /ws/nats-api}: Admin, Owner and devices today; in enforce every person too, but only
     * while the subject filter is enabled and enforcing.
     */
    public ReactiveAuthorizationManager<AuthorizationContext> nats() {
        return nats;
    }
}
