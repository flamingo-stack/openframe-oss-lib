package com.openframe.gateway.config.ws.nats;

import com.openframe.gateway.config.ws.RequestJwtClaimsReader;
import com.openframe.gateway.config.ws.nats.jetstream.SessionConsumerRegistry;
import com.openframe.gateway.config.ws.nats.policy.NatsSubjectPolicy;
import com.openframe.gateway.config.ws.nats.policy.NatsSubjectPolicyFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.util.context.ContextView;

import java.util.List;

import static com.openframe.gateway.tenant.TenantRoutingHeaders.TENANT_NS_HEADER;
import static org.springframework.util.StringUtils.hasText;

/**
 * Builds the {@link NatsClientContext} of a session once, at the upgrade. Every client logs in to
 * NATS as the same shared user, so the only thing that tells one client from another is the JWT
 * the gateway accepted: its role says what kind of client this is ({@code AGENT} with a
 * {@code machine_id} is a device, {@code ADMIN} is a user), and the policy that scopes its subjects
 * can only be compiled once that identity is known. A token that fits neither has no identity here.
 */
@Component
@RequiredArgsConstructor
public class NatsClientContextFactory {

    static final String AGENT_ROLE = "AGENT";
    static final String ADMIN_ROLE = "ADMIN";
    private static final String BEARER_PREFIX = "Bearer ";

    private final RequestJwtClaimsReader requestJwtClaimsReader;
    private final NatsSubjectPolicyFactory natsSubjectPolicyFactory;

    /**
     * @throws IllegalStateException when the token carries neither a device nor an admin identity,
     * or an id that cannot be one subject token.
     */
    public NatsClientContext create(ServerWebExchange exchange, String path, String tenantId, ContextView reactorContext) {
        NatsClientIdentity identity = identityOf(exchange);
        NatsSubjectPolicy policy = natsSubjectPolicyFactory.policyFor(identity);
        HttpHeaders headers = upgradeHeaders(exchange);
        String bearerToken = bearerTokenOf(headers);
        String tenantNamespace = headers.getFirst(TENANT_NS_HEADER);
        return NatsClientContext.builder()
                .identity(identity)
                .tenantId(tenantId)
                .path(path)
                .policy(policy)
                .consumerRegistry(new SessionConsumerRegistry())
                .reactorContext(reactorContext)
                .bearerToken(bearerToken)
                .tenantNamespace(tenantNamespace)
                .build();
    }

    private static HttpHeaders upgradeHeaders(ServerWebExchange exchange) {
        ServerHttpRequest request = exchange.getRequest();
        return request == null ? HttpHeaders.EMPTY : request.getHeaders();
    }

    private static String bearerTokenOf(HttpHeaders headers) {
        String authorization = headers.getFirst(HttpHeaders.AUTHORIZATION);
        if (!isBearerCredential(authorization)) {
            return null;
        }
        int prefixLength = BEARER_PREFIX.length();
        return authorization.substring(prefixLength);
    }

    private static boolean isBearerCredential(String authorization) {
        return hasText(authorization) && authorization.startsWith(BEARER_PREFIX);
    }

    private NatsClientIdentity identityOf(ServerWebExchange exchange) {
        List<String> roles = requestJwtClaimsReader.getRoles(exchange);
        if (roles.contains(AGENT_ROLE)) {
            return deviceIdentityOf(exchange);
        }
        if (roles.contains(ADMIN_ROLE)) {
            return userIdentityOf(exchange);
        }
        throw new IllegalStateException("Token carries neither the AGENT nor the ADMIN role: " + roles);
    }

    private NatsClientIdentity deviceIdentityOf(ServerWebExchange exchange) {
        return requestJwtClaimsReader.getMachineId(exchange)
                .map(NatsClientIdentity::device)
                .orElseThrow(() -> new IllegalStateException("AGENT token carries no machine_id"));
    }

    private NatsClientIdentity userIdentityOf(ServerWebExchange exchange) {
        String userId = requestJwtClaimsReader.getUserId(exchange);
        return NatsClientIdentity.user(userId);
    }
}
