package com.openframe.external.service;

import java.util.Map;

/**
 * What the External API checks before it proxies an API key's call to one integrated tool. The proxy sends the
 * tool's own stored credentials, so a tool without a policy would give every key the tool's full admin API.
 */
@FunctionalInterface
public interface ToolProxyPolicy {

    /**
     * Admits the call or refuses it with a {@code ForbiddenException}.
     *
     * @param toolId   the tool the call is for, e.g. {@code fleetmdm-server}
     * @param method   the HTTP method
     * @param toolPath the path below {@code /tools/{toolId}}
     * @return the headers to add to the upstream request, empty when there are none
     */
    Map<String, String> admit(String toolId, String method, String toolPath);
}
