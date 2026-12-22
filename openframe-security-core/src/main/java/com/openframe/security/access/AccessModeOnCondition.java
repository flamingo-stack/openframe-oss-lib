package com.openframe.security.access;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.util.Map;

/**
 * Matches when {@code openframe.access.mode} is {@code shadow} or {@code enforce}, or when any tenant's entry in
 * {@code openframe.access.tenant-modes} is (the gateway decides per tenant, and its resolver must exist as soon as one
 * tenant needs it). Every value is read exactly as {@link AccessMode#parse} reads it, so a blank or missing value is
 * {@code off} here too.
 */
public class AccessModeOnCondition implements Condition {

    /** The one switch every service reads. */
    public static final String MODE_PROPERTY = "openframe.access.mode";

    /**
     * Per-tenant overrides of {@link #MODE_PROPERTY}, read by the gateway only: a map from the tenant's key to its
     * mode, e.g. {@code openframe.access.tenant-modes: {"tenant-5170-44": enforce}}.
     */
    public static final String TENANT_MODES_PROPERTY = "openframe.access.tenant-modes";

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String mode = context.getEnvironment().getProperty(MODE_PROPERTY);
        return AccessMode.parse(mode) != AccessMode.OFF || anyTenantOn(context.getEnvironment());
    }

    /** The per-tenant map's values; an absent map is empty. */
    public static Map<String, String> tenantModes(Environment environment) {
        return Binder.get(environment)
                .bind(TENANT_MODES_PROPERTY, Bindable.mapOf(String.class, String.class))
                .orElse(Map.of());
    }

    private static boolean anyTenantOn(Environment environment) {
        return tenantModes(environment).values().stream().anyMatch(value -> AccessMode.parse(value) != AccessMode.OFF);
    }
}
