package com.openframe.security.access;

import lombok.experimental.UtilityClass;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The catalogue permission a Fleet call through the integrated-tools proxy needs, the one mapping the gateway's browser
 * proxy ({@code /tools/fleetmdm-server/**}) and the External API's ({@code /tools/fleetmdm-server/**} for API keys)
 * both read (design doc #55, comment #204: "Fleet follows the role"; CU-17tkuw6b737):
 * <ul>
 *   <li>hosts, which the device page reads: Devices, View to read and Manage to write
 *   ({@code POST .../hosts/{id}/refetch});</li>
 *   <li>policies, queries and labels, the Monitoring pages: Monitoring, View to read and Manage to write
 *   ({@code POST .../queries/run} and {@code POST .../policies/delete} included).</li>
 * </ul>
 * A read is {@code GET} or {@code HEAD}; every other method writes. Anything else has no permission here, and each
 * caller refuses it to every role (it stays where the proxy was before roles: Admin and Owner on the gateway, Settings
 * Manage for an API key). The mapping is keyed by Fleet's resource, not by the endpoint allowlist's entries
 * ({@code openframe.fleet.multi-tenancy.allowed-endpoints}): the allowlist still decides which endpoints exist at all,
 * so released configuration keeps working unchanged, and an entry added there later under a mapped resource follows
 * that resource's area while one under a new resource stays refused until it is mapped here.
 * <p>
 * The path must be spelled plainly, {@code /api/<version>/fleet/<resource>[/...]}: a dot segment anywhere, an empty
 * segment before the resource or a resource in another case or encoding is no mapped call. Customer scope plays no
 * part: Fleet has no customer below the tenant (decision 2).
 */
@UtilityClass
public class FleetPermissions {

    /** The area of each Fleet resource, by its segment after {@code /api/<version>/fleet/}. */
    private static final Map<String, Area> AREAS = Map.of(
            "hosts", Area.DEVICES,
            "policies", Area.MONITORING,
            "queries", Area.MONITORING,
            "labels", Area.MONITORING);

    private static final Set<String> DOT_SEGMENTS = Set.of(".", "..");
    private static final Set<String> READS = Set.of("GET", "HEAD");
    private static final String API = "api";
    private static final String FLEET = "fleet";
    /** {@code ""} before the leading slash, then api, the version, fleet and the resource. */
    private static final int RESOURCE_INDEX = 4;

    /**
     * The permission a call needs, or empty when it is not a mapped Fleet call.
     *
     * @param method   the HTTP method, any case
     * @param toolPath the path below {@code /tools/fleetmdm-server}, e.g. {@code /api/latest/fleet/hosts/12}
     */
    public static Optional<String> permissionFor(String method, String toolPath) {
        Area area = areaOf(toolPath);
        if (area == null || method == null) {
            return Optional.empty();
        }
        return Optional.of(area.permission(isRead(method) ? Level.VIEW : Level.MANAGE));
    }

    /** The area of a plainly spelled Fleet resource path; null for anything else. */
    private static Area areaOf(String toolPath) {
        if (toolPath == null || !toolPath.startsWith("/")) {
            return null;
        }
        String[] segments = toolPath.split("/", -1);
        if (segments.length <= RESOURCE_INDEX || hasDotSegment(segments)) {
            return null;
        }
        boolean fleetApi = API.equals(segments[1]) && !segments[2].isEmpty() && FLEET.equals(segments[3]);
        return fleetApi ? AREAS.get(segments[RESOURCE_INDEX]) : null;
    }

    private static boolean hasDotSegment(String[] segments) {
        for (String segment : segments) {
            if (DOT_SEGMENTS.contains(segment)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRead(String method) {
        return READS.contains(method.toUpperCase(Locale.ROOT));
    }
}
