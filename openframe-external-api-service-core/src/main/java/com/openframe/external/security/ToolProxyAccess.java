package com.openframe.external.security;

import com.openframe.core.fleet.FleetEndpointMatcher;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.AccessRoleHierarchy;
import com.openframe.security.access.Area;
import com.openframe.security.access.CallerCustomers;
import com.openframe.security.access.HasAccess;
import com.openframe.security.access.Level;
import com.openframe.security.access.Permissions;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which permission an API key needs to call an integrated tool through {@code /tools/{toolId}/**} (design doc #55,
 * decision 17). Fleet follows the key's role: hosts need Devices, policies, queries and labels need Monitoring, View
 * to read and Manage to write. Anything else (another tool, a Fleet resource added to the allowlist later) needs
 * Settings Manage, as the proxy was Admin-only before roles. The proxy's own allowlist still decides which endpoints
 * exist at all ({@code ToolProxyPolicies}); this only decides who may call them.
 *
 * <p>A key limited to some customers is refused every call: the proxy runs each call as the tool's admin, and Fleet has
 * no customer below the tenant, so nothing would keep such a key inside its customers (decision 2).
 *
 * <p>Builds its own {@link AccessCheck} rather than injecting one: the bean is a plain component, loaded in every
 * mode, and the access configuration that defines {@code AccessCheck} is imported only in {@code enforce}.
 */
@Component("toolProxyAccess")
public class ToolProxyAccess {

    /** The first path segment after Fleet's API root, e.g. {@code hosts} in {@code /api/latest/fleet/hosts/12}. */
    private static final Pattern FLEET_RESOURCE = Pattern.compile("/fleet/([^/?]+)");

    /** The area of each Fleet resource the proxy allows. */
    private static final Map<String, Area> FLEET_AREAS = Map.of(
            "hosts", Area.DEVICES,
            "policies", Area.MONITORING,
            "queries", Area.MONITORING,
            "labels", Area.MONITORING);

    /** The permission for a call this class does not map. */
    private static final String UNMAPPED = Permissions.SETTINGS_MANAGE;

    private final AccessCheck accessCheck = new AccessCheck(AccessRoleHierarchy.create());

    /**
     * Whether {@code authentication} may make this call to the tool.
     *
     * @param toolId         the tool, e.g. {@code fleetmdm-server}
     * @param method         the HTTP method
     * @param requestUri     the request path, which holds the tool path
     * @param authentication the API key's authentication
     */
    public boolean canCall(String toolId, String method, String requestUri, Authentication authentication) {
        return hasEveryCustomer(authentication)
                && accessCheck.has(authentication, permissionFor(toolId, method, requestUri));
    }

    /** Whether {@code authentication} is not limited to some customers; an authentication without access is not. */
    static boolean hasEveryCustomer(Authentication authentication) {
        return !(authentication instanceof HasAccess hasAccess)
                || CallerCustomers.restrictionOf(hasAccess.getAccess()).isEmpty();
    }

    /** The permission a call needs; {@link #UNMAPPED} for anything but a mapped Fleet resource. */
    static String permissionFor(String toolId, String method, String requestUri) {
        if (!FleetEndpointMatcher.FLEET_TOOL_ID.equals(toolId) || requestUri == null) {
            return UNMAPPED;
        }
        Matcher resource = FLEET_RESOURCE.matcher(requestUri);
        Area area = resource.find() ? FLEET_AREAS.get(resource.group(1)) : null;
        if (area == null) {
            return UNMAPPED;
        }
        return area.permission(isRead(method) ? Level.VIEW : Level.MANAGE);
    }

    /** GET and HEAD read; every other method writes, {@code POST .../hosts/{id}/refetch} included. */
    private static boolean isRead(String method) {
        return HttpMethod.GET.matches(method) || HttpMethod.HEAD.matches(method);
    }
}
