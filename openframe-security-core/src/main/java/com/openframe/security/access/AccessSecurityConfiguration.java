package com.openframe.security.access;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;

/**
 * The access role hierarchy bean, imported by {@code GatewayAuthSecurityConfig} into every servlet service.
 */
@Configuration(proxyBeanMethods = false)
public class AccessSecurityConfiguration {

    /** Manage implies View, for every area. */
    @Bean
    static RoleHierarchy accessRoleHierarchy() {
        return AccessRoleHierarchy.create();
    }
}
