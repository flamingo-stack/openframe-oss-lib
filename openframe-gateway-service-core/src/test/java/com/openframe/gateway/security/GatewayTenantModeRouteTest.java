package com.openframe.gateway.security;

import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import com.openframe.gateway.security.access.AccessModes;
import com.openframe.gateway.security.access.MeshCentralSessionAccess;
import com.openframe.gateway.security.access.FleetToolAccess;
import com.openframe.gateway.security.access.MeshCentralToolAccess;
import com.openframe.gateway.security.access.ReactiveTokenAccess;
import com.openframe.gateway.security.access.StaffRouteAccess;
import com.openframe.gateway.security.filter.AddAuthorizationHeaderFilter;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.cookie.CookieService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.ReactiveAuthenticationManagerResolver;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtReactiveAuthenticationManager;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.security.web.server.WebFilterChainProxy;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.filter.reactive.ServerWebExchangeContextFilter;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Per-tenant modes through the real chain: the global mode off, one tenant on enforce and one on shadow, the tenant
 * taken from the trusted {@code X-Tenant-Ns} header. The enforced tenant follows the resolved access; every other
 * request, the shadow tenant's included, answers exactly as a gateway with every request off.
 */
class GatewayTenantModeRouteTest {

    private static final String ENFORCED = "tenant-5170-44";
    private static final String SHADOWED = "tenant-7-1";
    private static final String OTHER = "tenant-0";
    private static final String NO_TENANT = "<none>";

    private static final ReactiveJwtAuthenticationConverter LEGACY =
            new GatewaySecurityConfig().reactiveJwtAuthenticationConverter();

    private static final ReactiveTokenAccess STORE = new ReactiveTokenAccess(null, null) {
        @Override
        public Mono<Access> resolve(Jwt jwt) {
            return Mono.fromSupplier(() -> switch (jwt.getTokenValue()) {
                case "admin" -> Access.staff(BuiltInRole.ADMIN);
                case "technician", "technician-says-admin" -> Access.staff(BuiltInRole.TECHNICIAN);
                case "device" -> Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of()));
                default -> throw new IllegalArgumentException(jwt.getTokenValue());
            });
        }
    };

    private static final Map<String, List<String>> ROLES_CLAIM = Map.of(
            "admin", List.of("ADMIN"),
            "technician", List.of(),
            "technician-says-admin", List.of("ADMIN"),
            "device", List.of("AGENT"));

    private static final List<String> ROUTES = List.of("/api/graphql", "/chat/graphql", "/content/api/docs",
            "/ws/nats", "/tools/fleetmdm-server/api/v1/fleet/hosts", "/tools/fleetmdm-server/api/v1/fleet/software",
            "/ws/tools/meshcentral-server/meshrelay.ashx",
            "/ws/tools/meshcentral-server/control.ashx", "/tools/meshcentral-server/api/deviceStatus",
            "/clients/api/agents/heartbeat");

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
            "technician, /api/graphql, 200", "technician, /chat/graphql, 200", "technician, /content/api/docs, 200",
            "technician, /ws/nats, 200", "technician, /tools/fleetmdm-server/api/v1/fleet/hosts, 200",
            "technician, /tools/fleetmdm-server/api/v1/fleet/software, 403",
            "technician, /ws/tools/meshcentral-server/meshrelay.ashx, 200",
            "technician, /ws/tools/meshcentral-server/control.ashx, 200",
            "technician, /tools/meshcentral-server/api/deviceStatus, 200",
            "technician-says-admin, /tools/fleetmdm-server/api/v1/fleet/software, 403",
            "technician-says-admin, /ws/nats, 200",
            "admin, /api/graphql, 200", "admin, /tools/fleetmdm-server/api/v1/fleet/hosts, 200",
            "admin, /ws/tools/meshcentral-server/meshrelay.ashx, 200",
            "device, /clients/api/agents/heartbeat, 200", "device, /api/graphql, 403"
    })
    void theEnforcedTenant_followsTheResolvedAccess(String caller, String route, int expected) {
        assertThat(call(perTenantChain(), route, caller, ENFORCED)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "namespace {0}")
    @CsvSource({OTHER, SHADOWED, NO_TENANT, "TENANT-5170-44"})
    void everyOtherRequest_answersAsAGatewayWithEveryRequestOff(String namespace) {
        WebFilterChainProxy perTenant = perTenantChain();
        WebFilterChainProxy off = chain(AccessModes.global(AccessMode.OFF));

        for (String route : ROUTES) {
            for (String caller : ROLES_CLAIM.keySet()) {
                assertThat(call(perTenant, route, caller, namespace)).as("%s %s", caller, route)
                        .isEqualTo(call(off, route, caller, namespace));
            }
        }
        assertThat(call(perTenant, "/api/graphql", "technician", namespace)).isEqualTo(403);
        assertThat(call(perTenant, "/tools/fleetmdm-server/api/v1/fleet/hosts", "technician-says-admin", namespace))
                .isEqualTo(200);
    }

    @Test
    void withoutTenantRouting_theHeaderPicksNoMode() {
        AccessModes untrusted = AccessModes.of(new MockEnvironment()
                .withProperty("openframe.access.tenant-modes." + ENFORCED, "enforce"));
        WebFilterChainProxy proxy = chain(untrusted);

        assertThat(call(proxy, "/api/graphql", "technician", ENFORCED)).isEqualTo(403);
        assertThat(call(proxy, "/tools/fleetmdm-server/api/v1/fleet/hosts", "technician-says-admin", ENFORCED))
                .isEqualTo(200);
    }

    private static WebFilterChainProxy perTenantChain() {
        return chain(AccessModes.of(new MockEnvironment()
                .withProperty("openframe.gateway.tenant-routing.enabled", "true")
                .withProperty("openframe.access.mode", "off")
                .withProperty("openframe.access.tenant-modes." + ENFORCED, "enforce")
                .withProperty("openframe.access.tenant-modes." + SHADOWED, "shadow")));
    }

    private static WebFilterChainProxy chain(AccessModes modes) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("reactiveTokenAccess", STORE);
        JwtReactiveAuthenticationManager manager = new JwtReactiveAuthenticationManager(GatewayTenantModeRouteTest::decode);
        manager.setJwtAuthenticationConverter(
                GatewaySecurityConfig.jwtConverter(modes, LEGACY, beans.getBeanProvider(ReactiveTokenAccess.class)));
        ReactiveAuthenticationManagerResolver<ServerWebExchange> resolver = exchange -> Mono.just(manager);
        CookieService cookieService = new CookieService();
        ReflectionTestUtils.setField(cookieService, "cookieSameSite", "Lax");
        return new WebFilterChainProxy(new GatewaySecurityConfig().springSecurityFilterChain(ServerHttpSecurity.http(),
                resolver, new AddAuthorizationHeaderFilter(cookieService),
                new WsAwareAuthenticationEntryPoint(mock(GatewayTrafficMetrics.class)),
                new MeshCentralSessionAccess(modes, STORE, true), new MeshCentralToolAccess(modes),
                new FleetToolAccess(modes, STORE), new StaffRouteAccess(modes, true)));
    }

    private static Mono<Jwt> decode(String token) {
        Jwt.Builder jwt = Jwt.withTokenValue(token).header("alg", "none")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).subject(token)
                .claim("roles", ROLES_CLAIM.get(token)).claim("scope", "openid");
        if ("device".equals(token)) {
            jwt.claim("machine_id", "machine-1");
        } else {
            jwt.claim("userId", token).claim("tenant_id", "tenant-a");
        }
        return Mono.just(jwt.build());
    }

    /** Through the exchange-context filter the gateway registers ahead of security, as the real app runs. */
    private static int call(WebFilterChainProxy proxy, String path, String caller, String namespace) {
        MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.get(path)
                .header("Authorization", "Bearer " + caller);
        if (!NO_TENANT.equals(namespace)) {
            request.header("X-Tenant-Ns", namespace);
        }
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicBoolean reached = new AtomicBoolean();
        new ServerWebExchangeContextFilter().filter(exchange, ex -> proxy.filter(ex, last -> {
            reached.set(true);
            return Mono.empty();
        })).block();
        HttpStatus status = (HttpStatus) exchange.getResponse().getStatusCode();
        return reached.get() ? 200 : (status == null ? 200 : status.value());
    }
}
