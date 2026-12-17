package com.openframe.external.service;

import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.core.exception.InternalException;
import com.openframe.core.fleet.FleetEndpointMatcher;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.external.config.FleetProxyProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.openframe.core.constants.HttpHeaders.X_TENANT_ID;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * The {@link ToolProxyPolicy} of Fleet on SaaS: an endpoint allowlist shared with the dashboard gateway, and the
 * pod's tenant sent as {@code X-Tenant-Id} so the shared Fleet server answers for this tenant only.
 */
@Slf4j
@Component
public class FleetProxyGuard implements ToolProxyPolicy {

    private static final Set<String> DOT_SEGMENTS = Set.of(".", "..");
    private static final Set<String> SEPARATORS = Set.of("/", "\\");

    private final FleetEndpointMatcher allowedEndpoints;
    private final TenantIdProvider tenantIdProvider;

    public FleetProxyGuard(FleetProxyProperties properties, TenantIdProvider tenantIdProvider) {
        List<String> configuredEndpoints = properties.getAllowedEndpoints();
        this.allowedEndpoints = new FleetEndpointMatcher(configuredEndpoints);
        this.tenantIdProvider = tenantIdProvider;
    }

    /** Admits a listed endpoint and pins it to this pod's tenant; refuses anything else. */
    @Override
    public Map<String, String> admit(String toolId, String method, String toolPath) {
        requireAllowed(method, toolPath);
        return Map.of(X_TENANT_ID, tenantId());
    }

    public void requireAllowed(String method, String toolPath) {
        if (!isAllowed(method, toolPath)) {
            log.warn("Fleet endpoint not allowed for API keys: {} {}", method, toolPath);
            throw new ForbiddenException(ErrorCode.ENDPOINT_NOT_ALLOWED,
                    "Fleet endpoint not allowed: " + method + " " + toolPath);
        }
    }

    public String tenantId() {
        String tenantId = tenantIdProvider.getTenantId();
        if (isBlank(tenantId)) {
            throw new InternalException("No tenant id for the Fleet request");
        }
        return tenantId;
    }

    private boolean isAllowed(String method, String toolPath) {
        if (!hasPlainSegmentsOnly(toolPath)) {
            return false;
        }
        HttpMethod httpMethod = HttpMethod.valueOf(method);
        return allowedEndpoints.matches(httpMethod, toolPath);
    }

    private static boolean hasPlainSegmentsOnly(String toolPath) {
        PathContainer container = PathContainer.parsePath(toolPath);
        return container.elements().stream()
                .filter(PathContainer.PathSegment.class::isInstance)
                .map(PathContainer.PathSegment.class::cast)
                .allMatch(FleetProxyGuard::isPlainSegment);
    }

    private static boolean isPlainSegment(PathContainer.PathSegment segment) {
        String value = segment.valueToMatch();
        MultiValueMap<String, String> parameters = segment.parameters();
        return !isDotSegment(value) && !hasSeparator(value) && parameters.isEmpty();
    }

    private static boolean isDotSegment(String value) {
        return DOT_SEGMENTS.contains(value);
    }

    private static boolean hasSeparator(String value) {
        return SEPARATORS.stream().anyMatch(value::contains);
    }
}
