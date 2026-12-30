package com.openframe.gateway.security;

import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import com.openframe.gateway.security.access.AccessAwareJwtConverter;
import com.openframe.gateway.security.access.MeshCentralSessionAccess;
import com.openframe.gateway.security.access.FleetToolAccess;
import com.openframe.gateway.security.access.MeshCentralToolAccess;
import com.openframe.gateway.security.access.ReactiveTokenAccess;
import com.openframe.gateway.security.access.StaffRouteAccess;
import com.openframe.gateway.security.filter.AddAuthorizationHeaderFilter;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessUnavailableException;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.cookie.CookieService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ReactiveAuthenticationManagerResolver;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtReactiveAuthenticationManager;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.security.web.server.WebFilterChainProxy;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * The gateway's path rules with each {@code openframe.access.mode}, through real token conversion: off and shadow
 * answer exactly as today; enforce answers Admin, Owner and devices as today, lets a Technician whose token still
 * says {@code ADMIN} through on the service paths and NATS (as every person, the subject filter enforcing) and on
 * MeshCentral's remote sessions (with Remote sessions Manage), and refuses them every other tool.
 */
class GatewayAccessModeRouteTest {

    private static final ReactiveJwtAuthenticationConverter LEGACY =
            new GatewaySecurityConfig().reactiveJwtAuthenticationConverter();

    /** Who each bearer value is, as the store would resolve them; every user token still says ADMIN. */
    private static final ReactiveTokenAccess STORE = new ReactiveTokenAccess(null, null) {
        @Override
        public Mono<Access> resolve(Jwt jwt) {
            return switch (jwt.getTokenValue()) {
                case "admin" -> Mono.just(Access.staff(BuiltInRole.ADMIN));
                case "owner" -> Mono.just(Access.staff(BuiltInRole.OWNER));
                case "technician" -> Mono.just(Access.staff(BuiltInRole.TECHNICIAN));
                case "agent" -> Mono.just(Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of())));
                case "removed" -> Mono.error(new BadCredentialsException("user is not active"));
                default -> Mono.error(new AccessUnavailableException("down", new IllegalStateException()));
            };
        }
    };

    @ParameterizedTest(name = "{0} {1}: admin={2} owner={3} technician={4} agent={5}")
    @CsvSource({
            "OFF, /api/graphql, 200, 200, 200, 403",
            "OFF, /tools/fleet/api/x, 200, 200, 200, 403",
            "OFF, /ws/tools/meshcentral-server/meshrelay.ashx, 200, 200, 200, 403",
            "OFF, /clients/api/agents/heartbeat, 403, 403, 403, 200",
            "OFF, /ws/nats, 200, 200, 200, 200",
            "OFF, /chat/x, 200, 200, 200, 200",
            "SHADOW, /api/graphql, 200, 200, 200, 403",
            "SHADOW, /tools/fleet/api/x, 200, 200, 200, 403",
            "SHADOW, /ws/tools/meshcentral-server/meshrelay.ashx, 200, 200, 200, 403",
            "SHADOW, /clients/api/agents/heartbeat, 403, 403, 403, 200",
            "SHADOW, /ws/nats, 200, 200, 200, 200",
            "SHADOW, /chat/x, 200, 200, 200, 200",
            "ENFORCE, /api/graphql, 200, 200, 200, 403",
            "ENFORCE, /tools/fleet/api/x, 200, 200, 403, 403",
            "ENFORCE, /ws/tools/meshcentral-server/meshrelay.ashx, 200, 200, 200, 403",
            "ENFORCE, /ws/tools/meshcentral-server/meshrelay.ashx?p=1, 200, 200, 200, 403",
            "ENFORCE, /ws/tools/meshcentral-server/meshrelay.ashx?p=5, 200, 200, 200, 403",
            "ENFORCE, /ws/tools/meshcentral-server/control.ashx, 200, 200, 200, 403",
            "ENFORCE, /ws/tools/fleetmdm-server/x, 200, 200, 403, 403",
            "ENFORCE, /tools/meshcentral-server/api/deviceStatus, 200, 200, 200, 403",
            "ENFORCE, /tools/meshcentral-server/api/users, 200, 200, 403, 403",
            "ENFORCE, /tools/fleetmdm-server/api/v1/fleet/hosts, 200, 200, 200, 403",
            "ENFORCE, /tools/fleetmdm-server/api/v1/fleet/queries, 200, 200, 200, 403",
            "ENFORCE, /tools/fleetmdm-server/api/v1/fleet/software, 200, 200, 403, 403",
            "OFF, /tools/fleetmdm-server/api/v1/fleet/hosts, 200, 200, 200, 403",
            "SHADOW, /tools/fleetmdm-server/api/v1/fleet/hosts, 200, 200, 200, 403",
            "OFF, /ws/tools/meshcentral-server/control.ashx, 200, 200, 200, 403",
            "OFF, /tools/meshcentral-server/api/deviceStatus, 200, 200, 200, 403",
            "SHADOW, /tools/meshcentral-server/api/deviceStatus, 200, 200, 200, 403",
            "ENFORCE, /clients/api/agents/heartbeat, 403, 403, 403, 200",
            "ENFORCE, /ws/nats, 200, 200, 200, 200",
            "ENFORCE, /chat/x, 200, 200, 200, 200"
    })
    void eachModeAnswersPerPath(AccessMode mode, String path, int admin, int owner, int technician, int agent) {
        WebFilterChainProxy proxy = proxy(mode);

        assertThat(call(proxy, path, "admin")).as("admin").isEqualTo(admin);
        assertThat(call(proxy, path, "owner")).as("owner").isEqualTo(owner);
        assertThat(call(proxy, path, "technician")).as("technician").isEqualTo(technician);
        assertThat(call(proxy, path, "agent")).as("agent").isEqualTo(agent);
    }

    @ParameterizedTest
    @EnumSource(value = AccessMode.class, names = {"OFF", "SHADOW"})
    void offAndShadow_neverRefuseForTheStore(AccessMode mode) {
        WebFilterChainProxy proxy = proxy(mode);

        assertThat(call(proxy, "/api/graphql", "removed")).isEqualTo(200);
        assertThat(call(proxy, "/api/graphql", "store-down")).isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource({"/api/graphql", "/ws/tools/meshcentral-server/meshrelay.ashx"})
    void enforce_aRefusalIs401AndAnOutage503(String path) {
        WebFilterChainProxy proxy = proxy(AccessMode.ENFORCE);

        assertThat(call(proxy, path, "removed")).isEqualTo(401);
        MockServerWebExchange down = exchange(path, "store-down");
        run(proxy, down);
        assertThat(down.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(down.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
    }

    @ParameterizedTest
    @EnumSource(value = AccessMode.class, names = {"SHADOW", "ENFORCE"})
    void onWithoutTheResolver_failsAtStartup(AccessMode mode) {
        ObjectProvider<ReactiveTokenAccess> none = new StaticListableBeanFactory().getBeanProvider(ReactiveTokenAccess.class);

        assertThatThrownBy(() -> GatewaySecurityConfig.jwtConverter(mode, LEGACY, none))
                .isInstanceOf(NoSuchBeanDefinitionException.class);
    }

    @ParameterizedTest
    @EnumSource(value = AccessMode.class, names = {"SHADOW", "ENFORCE"})
    void onWithTheResolver_isTheAccessAwareConverter(AccessMode mode) {
        assertThat(GatewaySecurityConfig.jwtConverter(mode, LEGACY, store())).isInstanceOf(AccessAwareJwtConverter.class);
    }

    @ParameterizedTest(name = "\"{0}\" -> {1}")
    @CsvSource({"<missing>, OFF", "'', OFF", "off, OFF", "Shadow, SHADOW", "enforce, ENFORCE"})
    void theModeIsReadAsEveryServiceReadsIt(String value, AccessMode mode) {
        org.springframework.mock.env.MockEnvironment environment = new org.springframework.mock.env.MockEnvironment();
        if (!"<missing>".equals(value)) {
            environment.setProperty("openframe.access.mode", value);
        }

        assertThat(GatewaySecurityConfig.modeOf(environment)).isEqualTo(mode);
    }

    @org.junit.jupiter.api.Test
    void off_isTodaysConverterInstanceItself() {
        ObjectProvider<ReactiveTokenAccess> none = new StaticListableBeanFactory().getBeanProvider(ReactiveTokenAccess.class);

        assertThat(GatewaySecurityConfig.jwtConverter(AccessMode.OFF, LEGACY, none)).isSameAs(LEGACY);
    }

    private static WebFilterChainProxy proxy(AccessMode mode) {
        Converter<Jwt, Mono<AbstractAuthenticationToken>> converter = GatewaySecurityConfig.jwtConverter(mode, LEGACY, store());
        JwtReactiveAuthenticationManager manager = new JwtReactiveAuthenticationManager(GatewayAccessModeRouteTest::decode);
        manager.setJwtAuthenticationConverter(converter);
        ReactiveAuthenticationManagerResolver<ServerWebExchange> resolver = exchange -> Mono.just(manager);
        CookieService cookieService = new CookieService();
        ReflectionTestUtils.setField(cookieService, "cookieSameSite", "Lax");
        return new WebFilterChainProxy(new GatewaySecurityConfig().springSecurityFilterChain(ServerHttpSecurity.http(),
                resolver, new AddAuthorizationHeaderFilter(cookieService),
                new WsAwareAuthenticationEntryPoint(mock(GatewayTrafficMetrics.class)),
                new MeshCentralSessionAccess(mode, null, true), new MeshCentralToolAccess(mode),
                new FleetToolAccess(mode), new StaffRouteAccess(mode, true)));
    }

    private static ObjectProvider<ReactiveTokenAccess> store() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("reactiveTokenAccess", STORE);
        return beans.getBeanProvider(ReactiveTokenAccess.class);
    }

    /** Every user token says ADMIN, as today; the agent's says AGENT. */
    private static Mono<Jwt> decode(String token) {
        if (token.startsWith("forged")) {
            return Mono.error(new BadJwtException("bad token"));
        }
        List<String> roles = "agent".equals(token) ? List.of("AGENT") : List.of("ADMIN");
        Jwt.Builder jwt = Jwt.withTokenValue(token).header("alg", "none")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600))
                .subject(token).claim("roles", roles);
        if (!"agent".equals(token)) {
            jwt.claim("userId", token).claim("tenant_id", "tenant-a");
        }
        return Mono.just(jwt.build());
    }

    private static int call(WebFilterChainProxy proxy, String path, String token) {
        MockServerWebExchange exchange = exchange(path, token);
        boolean reached = run(proxy, exchange);
        HttpStatus status = (HttpStatus) exchange.getResponse().getStatusCode();
        return reached ? 200 : (status == null ? 200 : status.value());
    }

    private static MockServerWebExchange exchange(String path, String token) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(path).header("Authorization", "Bearer " + token));
    }

    private static boolean run(WebFilterChainProxy proxy, MockServerWebExchange exchange) {
        AtomicBoolean reached = new AtomicBoolean();
        proxy.filter(exchange, ex -> {
            reached.set(true);
            return Mono.empty();
        }).block();
        return reached.get();
    }
}
