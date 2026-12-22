package com.openframe.security.access;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when {@code openframe.access.mode} is {@code shadow} or {@code enforce}, read exactly as
 * {@link AccessMode#parse} reads it, so a blank or missing value is {@code off} here too.
 */
public class AccessModeOnCondition implements Condition {

    /** The one switch every service reads. */
    public static final String MODE_PROPERTY = "openframe.access.mode";

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String mode = context.getEnvironment().getProperty(MODE_PROPERTY);
        return AccessMode.parse(mode) != AccessMode.OFF;
    }
}
