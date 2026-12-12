package com.openframe.external.config;

import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.external.service.FleetProxyGuard;
import com.openframe.external.service.ToolProxyPolicies;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;

class ToolProxyPolicyConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(FleetProxyProperties.class)
            .withBean(TenantIdProvider.class, () -> mock(TenantIdProvider.class))
            .withBean(FleetProxyGuard.class)
            .withUserConfiguration(ToolProxyPolicyConfig.class);

    @Test
    void multiTenancyEnabled_otherToolsRefused() {
        runner.withPropertyValues("openframe.fleet.multi-tenancy.enabled=true").run(context -> {
            ToolProxyPolicies policies = context.getBean(ToolProxyPolicies.class);

            Throwable thrown = catchThrowable(() -> policies.forTool("meshcentral-server")
                    .admit("meshcentral-server", "GET", "/api/users"));

            assertThat(policies.forTool("fleetmdm-server")).isInstanceOf(FleetProxyGuard.class);
            assertThat(thrown).isInstanceOf(ForbiddenException.class);
        });
    }

    @Test
    void multiTenancyDisabled_everyToolOpen() {
        runner.withPropertyValues("openframe.fleet.multi-tenancy.enabled=false").run(context -> {
            ToolProxyPolicies policies = context.getBean(ToolProxyPolicies.class);

            assertThat(policies.forTool("meshcentral-server").admit("meshcentral-server", "GET", "/api/users")).isEmpty();
        });
    }

    @Test
    void multiTenancyUnset_everyToolOpen() {
        runner.run(context -> {
            ToolProxyPolicies policies = context.getBean(ToolProxyPolicies.class);

            assertThat(policies.forTool("fleetmdm-server").admit("fleetmdm-server", "POST", "/api/v1/fleet/x")).isEmpty();
        });
    }
}
