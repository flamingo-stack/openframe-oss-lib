package com.openframe.external.config;

import com.openframe.external.service.FleetProxyGuard;
import com.openframe.external.service.ToolProxyPolicies;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Which tools the External API proxies API keys to: Fleet only, through {@link FleetProxyGuard}.
 */
@Configuration(proxyBeanMethods = false)
public class ToolProxyPolicyConfig {

    /** Fleet through its endpoint allowlist and tenant pin; every other tool refused. */
    @Bean
    public ToolProxyPolicies toolProxyPolicies(FleetProxyGuard fleetProxyGuard) {
        return ToolProxyPolicies.fleetOnly(fleetProxyGuard);
    }
}
