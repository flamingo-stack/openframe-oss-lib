package com.openframe.external.config;

import com.openframe.external.service.FleetProxyGuard;
import com.openframe.external.service.ToolProxyPolicies;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Which tools the External API proxies to: Fleet only when Fleet is multi-tenant (SaaS), every tool on a
 * self-hosted install.
 */
@Configuration(proxyBeanMethods = false)
public class ToolProxyPolicyConfig {

    private static final String MULTI_TENANCY = "openframe.fleet.multi-tenancy";

    /** SaaS: Fleet through {@link FleetProxyGuard}, every other tool refused. */
    @Bean
    @ConditionalOnProperty(prefix = MULTI_TENANCY, name = "enabled", havingValue = "true")
    public ToolProxyPolicies fleetOnlyToolProxyPolicies(FleetProxyGuard fleetProxyGuard) {
        return ToolProxyPolicies.fleetOnly(fleetProxyGuard);
    }

    /** Self-hosted: every tool, as before. */
    @Bean
    @ConditionalOnProperty(prefix = MULTI_TENANCY, name = "enabled", havingValue = "false", matchIfMissing = true)
    public ToolProxyPolicies openToolProxyPolicies() {
        return ToolProxyPolicies.open();
    }
}
