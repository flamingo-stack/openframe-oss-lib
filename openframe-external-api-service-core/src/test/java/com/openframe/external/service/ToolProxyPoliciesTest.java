package com.openframe.external.service;

import com.openframe.core.exception.BaseException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ForbiddenException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class ToolProxyPoliciesTest {

    private static final String FLEET = "fleetmdm-server";
    private static final ToolProxyPolicy FLEET_POLICY = (toolId, method, toolPath) -> Map.of("X-Tenant-Id", "tenant-a");

    @Test
    void fleetOnly_fleet_usesFleetPolicy() {
        // setup
        ToolProxyPolicies policies = ToolProxyPolicies.fleetOnly(FLEET_POLICY);

        // execution
        Map<String, String> headers = policies.forTool(FLEET).admit(FLEET, "GET", "/api/v1/fleet/hosts");

        // verifications
        assertThat(headers).containsExactly(Map.entry("X-Tenant-Id", "tenant-a"));
    }

    @Test
    void fleetOnly_otherTool_refusedWithEndpointNotAllowed() {
        // setup
        ToolProxyPolicies policies = ToolProxyPolicies.fleetOnly(FLEET_POLICY);

        // execution
        Throwable thrown = catchThrowable(() -> policies.forTool("meshcentral-server")
                .admit("meshcentral-server", "GET", "/api/users"));

        // verifications
        assertThat(thrown).isInstanceOf(ForbiddenException.class).hasMessageContaining("meshcentral-server");
        assertThat(((BaseException) thrown).getErrorCode()).isEqualTo(ErrorCode.ENDPOINT_NOT_ALLOWED);
    }
}
