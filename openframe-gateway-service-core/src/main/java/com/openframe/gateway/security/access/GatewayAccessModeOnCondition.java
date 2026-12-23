package com.openframe.gateway.security.access;

import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessModeOnCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.util.Map;

/**
 * The gateway's {@link AccessModeOnCondition}: it matches when {@code openframe.access.mode} is on, or when any
 * tenant's entry in {@code openframe.access.tenant-modes} is, since the gateway decides per tenant and its resolver
 * must exist as soon as one tenant needs it. Only the gateway reads the per-tenant map: a service guarded by the
 * shared condition (External API refuses to start with the mode on) stays off when the map turns up in a shared
 * configuration.
 */
public class GatewayAccessModeOnCondition implements Condition {

    /**
     * Per-tenant overrides of {@link AccessModeOnCondition#MODE_PROPERTY}: a map from the tenant's namespace to its
     * mode, e.g. {@code openframe.access.tenant-modes: {"tenant-5170-44": enforce}}.
     */
    public static final String TENANT_MODES_PROPERTY = "openframe.access.tenant-modes";

    private final AccessModeOnCondition globalModeOn = new AccessModeOnCondition();

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return globalModeOn.matches(context, metadata) || anyTenantOn(context.getEnvironment());
    }

    /** The per-tenant map; an absent map is empty. */
    static Map<String, String> tenantModes(Environment environment) {
        return Binder.get(environment)
                .bind(TENANT_MODES_PROPERTY, Bindable.mapOf(String.class, String.class))
                .orElse(Map.of());
    }

    private static boolean anyTenantOn(Environment environment) {
        return tenantModes(environment).values().stream().anyMatch(value -> AccessMode.parse(value) != AccessMode.OFF);
    }
}
