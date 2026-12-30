package com.openframe.security.access;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches only when {@code openframe.access.mode} is {@code enforce}: for what must never run in {@code shadow},
 * such as method security on a chain whose shadow mode sets no authentication.
 */
public class AccessModeEnforceCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String mode = context.getEnvironment().getProperty(AccessModeOnCondition.MODE_PROPERTY);
        return AccessMode.parse(mode) == AccessMode.ENFORCE;
    }
}
