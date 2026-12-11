package com.openframe.security.access;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.core.annotation.AnnotationTemplateExpressionDefaults;

/**
 * The two beans the access annotations need, in every service that scans {@code com.openframe}:
 * <ul>
 *     <li>the role hierarchy, so a Manage permission passes a View check in method security and in the
 *     gateway's request rules;</li>
 *     <li>the template defaults, so {@code @RequiresPermission(Permissions.X)} fills its value into the
 *     {@code @PreAuthorize} expression.</li>
 * </ul>
 * Both are inert until a request carries the new authorities: today's tokens hold none of them.
 */
@Configuration(proxyBeanMethods = false)
public class AccessSecurityConfiguration {

    @Bean
    static RoleHierarchy accessRoleHierarchy() {
        return AccessRoleHierarchy.create();
    }

    @Bean
    static AnnotationTemplateExpressionDefaults accessAnnotationTemplateDefaults() {
        return new AnnotationTemplateExpressionDefaults();
    }
}
