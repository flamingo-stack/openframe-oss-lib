package com.openframe.gateway.security.access;

import com.openframe.gateway.tenant.TenantRoutingHeaders;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessModeOnCondition;
import org.springframework.core.env.Environment;
import org.springframework.web.filter.reactive.ServerWebExchangeContextFilter;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The gateway's {@code openframe.access.mode} per request: the global mode, unless the tenant the request is routed to
 * has its own entry in {@code openframe.access.tenant-modes}, keyed by the tenant's namespace:
 * <pre>
 * openframe:
 *   access:
 *     mode: "shadow"
 *     tenant-modes:
 *       "tenant-5170-44": "enforce"
 * </pre>
 * The namespace is the trusted {@code X-Tenant-Ns} header the shared gateway injects (it strips any a client sends),
 * so it is known before authentication and names the tenant being served, not the tenant a token was issued in (a
 * super-tenant Admin on a customer's tenant follows that customer's mode). It is read only when the gateway routes
 * tenants by those headers ({@code openframe.gateway.tenant-routing.enabled}); elsewhere a client could send it, so
 * every request takes the global mode. No header, no entry, or an unknown tenant: the global mode. Every value is read
 * as {@link AccessMode#parse} reads it, so missing or blank is off.
 */
public final class AccessModes {

    /** The property that says the tenant headers are trusted. */
    static final String TENANT_ROUTING_PROPERTY = "openframe.gateway.tenant-routing.enabled";

    private final AccessMode global;
    private final Map<String, AccessMode> byTenantNamespace;
    private final boolean tenantHeadersTrusted;

    AccessModes(AccessMode global, Map<String, AccessMode> byTenantNamespace, boolean tenantHeadersTrusted) {
        this.global = Objects.requireNonNull(global, "global");
        this.byTenantNamespace = Map.copyOf(byTenantNamespace);
        this.tenantHeadersTrusted = tenantHeadersTrusted;
    }

    /** One mode for every request, as before per-tenant modes existed. */
    public static AccessModes global(AccessMode mode) {
        return new AccessModes(mode, Map.of(), false);
    }

    /** The modes the environment configures. */
    public static AccessModes of(Environment environment) {
        AccessMode global = AccessMode.parse(environment.getProperty(AccessModeOnCondition.MODE_PROPERTY));
        Map<String, AccessMode> byTenant = new HashMap<>();
        GatewayAccessModeOnCondition.tenantModes(environment)
                .forEach((tenant, mode) -> byTenant.put(tenant, AccessMode.parse(mode)));
        boolean trusted = environment.getProperty(TENANT_ROUTING_PROPERTY, Boolean.class, false);
        return new AccessModes(global, byTenant, trusted);
    }

    /** The mode for the tenant this request is routed to; the global mode without a request. */
    public AccessMode modeFor(ServerWebExchange exchange) {
        if (exchange == null || !tenantHeadersTrusted || byTenantNamespace.isEmpty()) {
            return global;
        }
        String namespace = TenantRoutingHeaders.tenantNamespace(exchange.getRequest());
        return namespace == null ? global : byTenantNamespace.getOrDefault(namespace, global);
    }

    /**
     * The mode of the request whose Reactor context this runs in, read through the exchange
     * {@link ServerWebExchangeContextFilter} put there; the global mode outside a request.
     */
    public Mono<AccessMode> current() {
        return Mono.deferContextual(context -> Mono.just(
                modeFor(ServerWebExchangeContextFilter.getExchange(context).orElse(null))));
    }

    /** Whether any request can be in {@code mode}: the global mode or a tenant's. */
    public boolean anyIn(AccessMode mode) {
        return global == mode || (tenantHeadersTrusted && byTenantNamespace.containsValue(mode));
    }

    /** Whether every request is off: nothing resolves access, as before the catalogue. */
    public boolean allOff() {
        return !anyIn(AccessMode.SHADOW) && !anyIn(AccessMode.ENFORCE);
    }

    public AccessMode global() {
        return global;
    }
}
