package com.openframe.external.service;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.core.fleet.FleetEndpointMatcher;

import java.util.Map;

/**
 * The {@link ToolProxyPolicy} of each tool the External API proxies to, and the one for every other tool.
 *
 * @param byTool     the policy of each named tool
 * @param otherTools the policy of a tool {@code byTool} does not name
 */
public record ToolProxyPolicies(Map<String, ToolProxyPolicy> byTool, ToolProxyPolicy otherTools) {

    /** Admits a call as it is, with no extra headers. */
    private static final ToolProxyPolicy OPEN = (toolId, method, toolPath) -> Map.of();

    public ToolProxyPolicies {
        byTool = Map.copyOf(byTool);
    }

    /**
     * Multi-tenant (SaaS): Fleet through its endpoint allowlist and tenant pin, every other tool refused. A tool
     * opens to API keys only with a policy of its own.
     */
    public static ToolProxyPolicies fleetOnly(ToolProxyPolicy fleet) {
        return new ToolProxyPolicies(Map.of(FleetEndpointMatcher.FLEET_TOOL_ID, fleet), ToolProxyPolicies::refuse);
    }

    /** Self-hosted: one organisation owns the tools, every call passes as it is. */
    public static ToolProxyPolicies open() {
        return new ToolProxyPolicies(Map.of(), OPEN);
    }

    /** The policy for {@code toolId}. */
    public ToolProxyPolicy forTool(String toolId) {
        return byTool.getOrDefault(toolId, otherTools);
    }

    /** Refuses a call to a tool that has no policy. */
    private static Map<String, String> refuse(String toolId, String method, String toolPath) {
        throw new ForbiddenException(ErrorCode.ENDPOINT_NOT_ALLOWED, "Tool not available through the External API: " + toolId);
    }
}
