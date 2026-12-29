package com.openframe.gateway.security.access;

import com.openframe.security.access.AccessMode;
import com.openframe.security.access.CustomerScope;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The customer limit of a person admitted to MeshCentral's control channel, handed from the authorization
 * ({@link MeshCentralSessionAccess}) to the socket, which drops (enforce) or logs (shadow) every command aimed at a
 * device outside it (CU-17tkuw6jdu2). Only a limited person gets one: people with every customer, and every request
 * with the mode off, are relayed as before.
 *
 * @param mode     {@link AccessMode#ENFORCE} to drop, {@link AccessMode#SHADOW} to log and relay
 * @param scope    the customers the person may reach; never every customer
 * @param caller   the person's name, for the log
 * @param tenantId the tenant the request is routed to ({@code X-Tenant-Id}), for the device lookup; may be null
 */
public record MeshCentralDeviceGuard(AccessMode mode, CustomerScope scope, String caller, String tenantId) {

    /** The exchange attribute the guard travels in, from the authorization to the socket. */
    public static final String ATTRIBUTE = MeshCentralDeviceGuard.class.getName();

    public MeshCentralDeviceGuard {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(scope, "scope");
    }

    /** Whether the guard drops what it refuses, rather than only logging it. */
    public boolean enforcing() {
        return mode == AccessMode.ENFORCE;
    }

    /** The guard the authorization left on this exchange, if any. */
    public static Optional<MeshCentralDeviceGuard> of(ServerWebExchange exchange) {
        return Optional.ofNullable(exchange.getAttribute(ATTRIBUTE));
    }

    /**
     * The one value of query parameter {@code name}, as MeshCentral (Express) reads it; empty when it is missing,
     * repeated, or also spelled with the bracket syntax Express turns into an array or object ({@code nodeid[]=},
     * {@code nodeid[x]=}), since MeshCentral would then not read the value the gateway checked.
     */
    static Optional<String> singleQueryValue(ServerHttpRequest request, String name) {
        String bracketed = name + "[";
        boolean lookalike = request.getQueryParams().keySet().stream()
                .anyMatch(key -> key != null && key.startsWith(bracketed));
        List<String> values = request.getQueryParams().get(name);
        if (lookalike || values == null || values.size() != 1) {
            return Optional.empty();
        }
        return Optional.ofNullable(values.getFirst());
    }
}
