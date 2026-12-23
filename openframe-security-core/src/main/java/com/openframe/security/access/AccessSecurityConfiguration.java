package com.openframe.security.access;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;

/**
 * The access role hierarchy and the {@link AccessCheck} the authorization beans use, imported by
 * {@code GatewayAuthSecurityConfig} into every servlet service.
 */
@Configuration(proxyBeanMethods = false)
public class AccessSecurityConfiguration {

    /** Manage implies View for every area, and today's roles imply what they allow today. */
    @Bean
    static RoleHierarchy accessRoleHierarchy() {
        return AccessRoleHierarchy.create();
    }

    /** {@code hasAuthority} through the hierarchy, for authorization beans that pick the permission per object. */
    @Bean
    static AccessCheck accessCheck(RoleHierarchy accessRoleHierarchy) {
        return new AccessCheck(accessRoleHierarchy);
    }
}
