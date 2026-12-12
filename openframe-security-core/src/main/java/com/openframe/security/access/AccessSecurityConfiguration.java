package com.openframe.security.access;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;

/**
 * The role hierarchy, in every service that scans {@code com.openframe}, so a Manage permission passes a View
 * check in servlet method security and request rules (not in the reactive gateway, see
 * {@link AccessRoleHierarchy}). Inert until a request carries the new
 * authorities: today's tokens hold none of them.
 *
 * <p>No {@code AnnotationTemplateExpressionDefaults} bean: Spring Security 7 fills {@code '{value}'} into a
 * meta-annotation's {@code @PreAuthorize} by default, which {@code AccessAnnotationsTest} relies on.
 */
@Configuration(proxyBeanMethods = false)
public class AccessSecurityConfiguration {

    /** Manage implies View, for every area. */
    @Bean
    static RoleHierarchy accessRoleHierarchy() {
        return AccessRoleHierarchy.create();
    }
}
