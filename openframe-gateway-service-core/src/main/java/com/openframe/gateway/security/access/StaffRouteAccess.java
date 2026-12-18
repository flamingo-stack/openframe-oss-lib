package com.openframe.gateway.security.access;

import com.openframe.gateway.security.GatewaySecurityConfig;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.PrincipalType;
import org.springframework.security.authorization.AuthorityReactiveAuthorizationManager;
import org.springframework.security.authorization.ReactiveAuthorizationManager;
import org.springframework.security.web.server.authorization.AuthorizationContext;

import java.util.Objects;

/**
 * Who passes the gateway on the console's service paths ({@code /api/**}, {@code /chat/**}, {@code /content/**}).
 * <ul>
 *   <li>{@code off} and {@code shadow}: today's rule, the very same managers {@code hasRole} and {@code hasAnyRole}
 *   build ({@code ROLE_ADMIN}, plus {@code ROLE_AGENT} where a device is let in).</li>
 *   <li>{@code enforce}: every person ({@code STAFF}, which the resolved access grants Owner, Admin, Technician,
 *   Read-only and custom roles alike), plus a device where one is let in today. The services behind the gateway
 *   check the permission of each operation, so the gateway no longer stands in for them with {@code ROLE_ADMIN}.</li>
 * </ul>
 * {@code shadow} logs nothing here: on these paths {@code enforce} only admits people below Admin, whom today's rule
 * refuses because their token carries no {@code ADMIN}, and never refuses anyone today's rule admits. A token whose
 * {@code roles} claim disagrees with the resolved access is already logged by {@link AccessAwareJwtConverter}.
 * Devices, API keys ({@code /external-api}, checked by their own filter) and the tool paths are not affected.
 */
public final class StaffRouteAccess {

    /** The authority every person holds once resolved; never in a token converted with the mode off. */
    static final String STAFF = PrincipalType.STAFF.authority();

    private static final String ROLE_AGENT = AccessAwareJwtConverter.ROLE_PREFIX + "AGENT";

    private final ReactiveAuthorizationManager<AuthorizationContext> staff;
    private final ReactiveAuthorizationManager<AuthorizationContext> staffOrDevice;

    public StaffRouteAccess(AccessMode mode) {
        Objects.requireNonNull(mode, "mode");
        if (mode == AccessMode.ENFORCE) {
            this.staff = AuthorityReactiveAuthorizationManager.hasAuthority(STAFF);
            this.staffOrDevice = AuthorityReactiveAuthorizationManager.hasAnyAuthority(STAFF, ROLE_AGENT);
        } else {
            this.staff = AuthorityReactiveAuthorizationManager.hasRole(GatewaySecurityConfig.ADMIN);
            this.staffOrDevice = AuthorityReactiveAuthorizationManager.hasAnyRole(GatewaySecurityConfig.AGENT,
                    GatewaySecurityConfig.ADMIN);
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
}
