package com.openframe.gateway.security;

import com.openframe.gateway.metrics.GatewayTrafficMetrics;
import com.openframe.gateway.security.access.MeshCentralSessionAccess;
import com.openframe.gateway.security.access.FleetToolAccess;
import com.openframe.gateway.security.access.MeshCentralToolAccess;
import com.openframe.gateway.security.access.ReactiveTokenAccess;
import com.openframe.gateway.security.access.StaffRouteAccess;
import com.openframe.gateway.security.filter.AddAuthorizationHeaderFilter;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.cookie.CookieService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.ReactiveAuthenticationManagerResolver;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity.CorsSpec;
import org.springframework.security.config.web.server.ServerHttpSecurity.CsrfSpec;
import org.springframework.security.config.web.server.ServerHttpSecurity.FormLoginSpec;
import org.springframework.security.config.web.server.ServerHttpSecurity.HttpBasicSpec;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtReactiveAuthenticationManager;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.WebFilterChainProxy;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static com.openframe.gateway.config.ws.WebSocketGatewayConfig.NATS_API_WS_ENDPOINT_PATH;
import static com.openframe.gateway.config.ws.WebSocketGatewayConfig.NATS_WS_ENDPOINT_PATH;
import static com.openframe.gateway.security.PathConstants.API_PREFIX;
import static com.openframe.gateway.security.PathConstants.CHAT_PREFIX;
import static com.openframe.gateway.security.PathConstants.CLIENTS_PREFIX;
import static com.openframe.gateway.security.PathConstants.CONTENT_PREFIX;
import static com.openframe.gateway.security.PathConstants.INSTALLER_FILE_INFO_PATH;
import static com.openframe.gateway.security.PathConstants.INSTALLER_FILE_PATH;
import static com.openframe.gateway.security.PathConstants.TOOLS_PREFIX;
import static com.openframe.gateway.security.PathConstants.WS_TOOLS_PREFIX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Every gateway route against every caller in every {@code openframe.access.mode}, through real token conversion.
 * People below Admin carry the token the auth server issues them: no {@code ADMIN} in {@code roles}.
 * <ul>
 *   <li>off and shadow: exactly today's chain (compared, path by path and caller by caller, with a copy of the chain
 *   as it was before the change), so a person below Admin is refused everywhere a role is needed;</li>
 *   <li>enforce: every person passes {@code /api}, {@code /chat} and {@code /content}, and NATS while the subject
 *   filter is enabled and enforcing (Admin and devices only otherwise); the tools stay Admin only, but for MeshCentral's
 *   remote sessions (relay, control channel, device status read), which follow Remote sessions Manage, and Fleet's
 *   mapped calls (hosts: Devices, queries: Monitoring), an unmapped Fleet call staying Admin only; devices, API
 *   keys and anonymous callers answer as today.</li>
 * </ul>
 */
class GatewayStaffRouteMatrixTest {

    private static final ReactiveJwtAuthenticationConverter LEGACY =
            new GatewaySecurityConfig().reactiveJwtAuthenticationConverter();

    /** A custom role: tickets at Manage, devices at View, one customer. */
    private static final Access.WithRole CUSTOM = new Access.WithRole(PrincipalType.STAFF, "6650c0ffee0000000000c001",
            AccessLevels.of(Map.of(Area.TICKETS, Level.MANAGE, Area.DEVICES, Level.VIEW)),
            CustomerScope.of(Set.of("org-a")));

    /** The same custom role over every customer. */
    private static final Access.WithRole CUSTOM_ALL_CUSTOMERS = new Access.WithRole(PrincipalType.STAFF,
            "6650c0ffee0000000000c001", CUSTOM.levels(), CustomerScope.allCustomers());

    /** A person whose assignment names no role, or a deleted one: no levels, no customers. */
    private static final Access.WithRole NO_ROLE = new Access.WithRole(PrincipalType.STAFF, "6650c0ffee00000000000dead",
            AccessLevels.none(), CustomerScope.of(Set.of()));

    /** Who each bearer value resolves to in the store. */
    private static final ReactiveTokenAccess STORE = new ReactiveTokenAccess(null, null) {
        @Override
        public Mono<Access> resolve(Jwt jwt) {
            return Mono.fromSupplier(() -> switch (jwt.getTokenValue()) {
                case "owner" -> Access.staff(BuiltInRole.OWNER);
                case "admin" -> Access.staff(BuiltInRole.ADMIN);
                case "technician" -> Access.staff(BuiltInRole.TECHNICIAN);
                case "read-only" -> Access.staff(BuiltInRole.READ_ONLY);
                case "custom" -> CUSTOM;
                case "custom-all" -> CUSTOM_ALL_CUSTOMERS;
                case "no-role", "forged-staff-claim" -> NO_ROLE;
                case "device" -> Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of()));
                default -> throw new IllegalArgumentException("not in the store: " + jwt.getTokenValue());
            });
        }
    };

    /** The {@code roles} claim the auth server puts in each person's token, and the device's. */
    private static final Map<String, List<String>> ROLES_CLAIM = Map.of(
            "owner", List.of("OWNER", "ADMIN"),
            "admin", List.of("ADMIN"),
            "technician", List.of(),
            "read-only", List.of(),
            "custom", List.of(),
            "custom-all", List.of(),
            "no-role", List.of(),
            "device", List.of("AGENT"));

    private static final String API = API_PREFIX + "/graphql";
    private static final String ROUTER = API_PREFIX + "/router/graphql";
    private static final String CHAT = CHAT_PREFIX + "/graphql";
    private static final String CHAT_CONTENT = CHAT_PREFIX + "/content/api/chat";
    private static final String CONTENT = CONTENT_PREFIX + "/api/tickets";
    private static final String TOOLS = TOOLS_PREFIX + "/fleetmdm-server/api/v1/fleet/hosts";
    private static final String FLEET_QUERIES = TOOLS_PREFIX + "/fleetmdm-server/api/v1/fleet/queries";
    private static final String FLEET_UNMAPPED = TOOLS_PREFIX + "/fleetmdm-server/api/v1/fleet/software";
    private static final String TOOLS_AGENT = TOOLS_PREFIX + "/agent/fleetmdm-server/x";
    private static final String MESH_RELAY = WS_TOOLS_PREFIX + "/meshcentral-server/meshrelay.ashx";
    private static final String MESH_CONTROL = WS_TOOLS_PREFIX + "/meshcentral-server/control.ashx";
    private static final String MESH_DEVICE_STATUS = TOOLS_PREFIX + "/meshcentral-server/api/deviceStatus";
    private static final String MESH_OTHER_HTTP = TOOLS_PREFIX + "/meshcentral-server/api/users";
    private static final String WS_TOOLS_AGENT = WS_TOOLS_PREFIX + "/agent/meshcentral-server/agent.ashx";
    private static final String CLIENTS = CLIENTS_PREFIX + "/api/agents/heartbeat";
    private static final String CLIENT_TOKEN = CLIENTS_PREFIX + "/oauth/token";
    private static final String EXTERNAL_API = "/external-api/v1/devices";
    private static final String FRONTEND = "/dashboard";
    private static final String INSTALLER_FILE = API_PREFIX + "/installer/file/abcdefABCDEF0123456789abcdefABCD";
    private static final String INSTALLER_FILE_INFO = INSTALLER_FILE + "/info";

    private static final List<String> ROUTES = List.of(API, ROUTER, CHAT, CHAT_CONTENT, CONTENT, NATS_WS_ENDPOINT_PATH,
            NATS_API_WS_ENDPOINT_PATH, TOOLS, FLEET_QUERIES, FLEET_UNMAPPED, TOOLS_AGENT, MESH_RELAY, MESH_CONTROL, MESH_DEVICE_STATUS, MESH_OTHER_HTTP,
            WS_TOOLS_AGENT, CLIENTS, CLIENT_TOKEN, EXTERNAL_API, FRONTEND, INSTALLER_FILE, INSTALLER_FILE_INFO);

    private static final List<String> BELOW_ADMIN = List.of("technician", "read-only", "custom", "custom-all", "no-role");
    private static final List<String> NO_BEARER = List.of("api-key", "anonymous");

    /** The routes open to anyone: the chain lets them through, their own filters (API key, client auth) decide. */
    private static final Set<String> OPEN = Set.of(CLIENT_TOKEN, EXTERNAL_API, FRONTEND, INSTALLER_FILE,
            INSTALLER_FILE_INFO);

    /** Admin and Owner, in every mode: everything but the device routes. */
    private static final Set<String> ADMIN_PASSES = Set.of(API, ROUTER, CHAT, CHAT_CONTENT, CONTENT,
            NATS_WS_ENDPOINT_PATH, NATS_API_WS_ENDPOINT_PATH, TOOLS, FLEET_QUERIES, FLEET_UNMAPPED, MESH_RELAY, MESH_CONTROL, MESH_DEVICE_STATUS,
            MESH_OTHER_HTTP, CLIENT_TOKEN, EXTERNAL_API, FRONTEND, INSTALLER_FILE, INSTALLER_FILE_INFO);

    /** A device, in every mode. */
    private static final Set<String> DEVICE_PASSES = Set.of(CHAT, CHAT_CONTENT, CONTENT, NATS_WS_ENDPOINT_PATH,
            NATS_API_WS_ENDPOINT_PATH, TOOLS_AGENT, WS_TOOLS_AGENT, CLIENTS, CLIENT_TOKEN, EXTERNAL_API, FRONTEND,
            INSTALLER_FILE, INSTALLER_FILE_INFO);

    /** A person below Admin in enforce: the service paths, where the services check each operation. */
    private static final Set<String> STAFF_PASSES_IN_ENFORCE = Set.of(API, ROUTER, CHAT, CHAT_CONTENT, CONTENT,
            CLIENT_TOKEN, EXTERNAL_API, FRONTEND, INSTALLER_FILE, INSTALLER_FILE_INFO);

    /** MeshCentral's remote sessions, which a person below Admin reaches in enforce with Remote sessions Manage. */
    private static final Set<String> REMOTE_SESSIONS = Set.of(MESH_RELAY, MESH_CONTROL, MESH_DEVICE_STATUS);

    /** The people below Admin who hold Remote sessions Manage: the Technician. */
    private static final Set<String> HOLD_REMOTE_SESSIONS_MANAGE = Set.of("technician");

    /**
     * Fleet's host reads and the people below Admin who hold Devices View: every role here but the one without levels
     * (the custom role limited to one customer too, since Fleet has no customer below the tenant).
     */
    private static final Set<String> FLEET_HOSTS = Set.of(TOOLS);
    private static final Set<String> HOLD_DEVICES_VIEW = Set.of("technician", "read-only", "custom", "custom-all");

    /** Fleet's Monitoring reads and the people below Admin who hold Monitoring View: the Technician and Read-only. */
    private static final Set<String> FLEET_MONITORING = Set.of(FLEET_QUERIES);
    private static final Set<String> HOLD_MONITORING_VIEW = Set.of("technician", "read-only");

    /** NATS, which a person below Admin reaches in enforce only while the subject filter scopes them. */
    private static final Set<String> NATS = Set.of(NATS_WS_ENDPOINT_PATH, NATS_API_WS_ENDPOINT_PATH);

    static Stream<Arguments> matrix() {
        List<Arguments> rows = new ArrayList<>();
        for (AccessMode mode : AccessMode.values()) {
            for (boolean natsFilterEnforcing : new boolean[]{true, false}) {
                for (String route : ROUTES) {
                    rows.add(Arguments.of(mode, natsFilterEnforcing, "owner", route, ADMIN_PASSES.contains(route) ? 200 : 403));
                    rows.add(Arguments.of(mode, natsFilterEnforcing, "admin", route, ADMIN_PASSES.contains(route) ? 200 : 403));
                    rows.add(Arguments.of(mode, natsFilterEnforcing, "device", route, DEVICE_PASSES.contains(route) ? 200 : 403));
                    for (String person : BELOW_ADMIN) {
                        rows.add(Arguments.of(mode, natsFilterEnforcing, person, route,
                                belowAdmin(mode, natsFilterEnforcing, person, route)));
                    }
                    for (String caller : NO_BEARER) {
                        rows.add(Arguments.of(mode, natsFilterEnforcing, caller, route, OPEN.contains(route) ? 200 : 401));
                    }
                }
            }
        }
        return rows.stream();
    }

    private static int belowAdmin(AccessMode mode, boolean natsFilterEnforcing, String person, String route) {
        if (mode != AccessMode.ENFORCE) {
            return OPEN.contains(route) ? 200 : 403;
        }
        boolean passes = STAFF_PASSES_IN_ENFORCE.contains(route) || (natsFilterEnforcing && NATS.contains(route))
                || (HOLD_REMOTE_SESSIONS_MANAGE.contains(person) && REMOTE_SESSIONS.contains(route))
                || (HOLD_DEVICES_VIEW.contains(person) && FLEET_HOSTS.contains(route))
                || (HOLD_MONITORING_VIEW.contains(person) && FLEET_MONITORING.contains(route));
        return passes ? 200 : 403;
    }

    @ParameterizedTest(name = "{0} natsFilterEnforcing={1} {2} {3} -> {4}")
    @MethodSource("matrix")
    void eachCallerOnEachRoute(AccessMode mode, boolean natsFilterEnforcing, String caller, String route, int expected) {
        assertThat(call(chain(mode, natsFilterEnforcing), route, caller)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} natsFilterEnforcing={1}")
    @CsvSource({"OFF, true", "OFF, false", "SHADOW, true", "SHADOW, false"})
    void offAndShadow_answerEveryCallerOnEveryRouteAsTodaysChain(AccessMode mode, boolean natsFilterEnforcing) {
        WebFilterChainProxy changed = chain(mode, natsFilterEnforcing);
        WebFilterChainProxy today = todaysChain(mode);
        List<String> callers = new ArrayList<>(ROLES_CLAIM.keySet());
        callers.addAll(NO_BEARER);
        callers.add("forged-staff-claim");

        for (String route : ROUTES) {
            for (String caller : callers) {
                assertThat(call(changed, route, caller)).as("%s %s", caller, route).isEqualTo(call(today, route, caller));
            }
        }
    }

    /** A token can never carry the bare {@code STAFF} authority with the mode off: claims gain a prefix. */
    @Test
    void off_aStaffRoleOrScopeInTheTokenIsNotStaff() {
        WebFilterChainProxy off = chain(AccessMode.OFF, true);

        assertThat(call(off, API, "forged-staff-claim")).isEqualTo(403);
        assertThat(call(off, CHAT, "forged-staff-claim")).isEqualTo(403);
        assertThat(call(off, CONTENT, "forged-staff-claim")).isEqualTo(403);
        assertThat(call(off, NATS_WS_ENDPOINT_PATH, "forged-staff-claim")).isEqualTo(403);
    }

    private static WebFilterChainProxy chain(AccessMode mode, boolean natsFilterEnforcing) {
        return new WebFilterChainProxy(new GatewaySecurityConfig().springSecurityFilterChain(ServerHttpSecurity.http(),
                resolver(mode), addAuthorizationHeaderFilter(), entryPoint(), new MeshCentralSessionAccess(mode, null, true),
                new MeshCentralToolAccess(mode), new FleetToolAccess(mode),
                new StaffRouteAccess(mode, natsFilterEnforcing)));
    }

    /** The chain as it was before {@link StaffRouteAccess}: the reference for off and shadow. */
    private static WebFilterChainProxy todaysChain(AccessMode mode) {
        String admin = GatewaySecurityConfig.ADMIN;
        String agent = GatewaySecurityConfig.AGENT;
        SecurityWebFilterChain today = ServerHttpSecurity.http()
                .csrf(CsrfSpec::disable)
                .cors(CorsSpec::disable)
                .httpBasic(HttpBasicSpec::disable)
                .formLogin(FormLoginSpec::disable)
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationManagerResolver(resolver(mode))
                        .authenticationEntryPoint(entryPoint()))
                .addFilterBefore(addAuthorizationHeaderFilter(), SecurityWebFiltersOrder.AUTHENTICATION)
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(org.springframework.http.HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers(CLIENTS_PREFIX + "/metrics/**", CLIENTS_PREFIX + "/api/agents/register",
                                CLIENTS_PREFIX + "/api/agents/register/check",
                                CLIENTS_PREFIX + "/api/agents/reinstall", CLIENTS_PREFIX + "/api/agents/uninstall",
                                CLIENTS_PREFIX + "/api/installer/ticket", CLIENTS_PREFIX + "/api/release-version",
                                CLIENTS_PREFIX + "/oauth/token").permitAll()
                        .pathMatchers(org.springframework.http.HttpMethod.GET, INSTALLER_FILE_PATH, INSTALLER_FILE_INFO_PATH)
                        .permitAll()
                        .pathMatchers(API_PREFIX + "/**").hasRole(admin)
                        .pathMatchers(TOOLS_PREFIX + "/agent/**").hasRole(agent)
                        .pathMatchers(WS_TOOLS_PREFIX + "/agent/**").hasRole(agent)
                        .pathMatchers(NATS_WS_ENDPOINT_PATH).hasAnyRole(agent, admin)
                        .pathMatchers(NATS_API_WS_ENDPOINT_PATH).hasAnyRole(agent, admin)
                        .pathMatchers(CHAT_PREFIX + "/**").hasAnyRole(agent, admin)
                        .pathMatchers(CONTENT_PREFIX + "/**").hasAnyRole(agent, admin)
                        .pathMatchers(CLIENTS_PREFIX + "/**").hasRole(agent)
                        .pathMatchers(TOOLS_PREFIX + "/**").hasRole(admin)
                        .pathMatchers(WS_TOOLS_PREFIX + "/**").hasRole(admin)
                        .pathMatchers("/**").permitAll())
                .build();
        return new WebFilterChainProxy(today);
    }

    private static ReactiveAuthenticationManagerResolver<ServerWebExchange> resolver(AccessMode mode) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("reactiveTokenAccess", STORE);
        Converter<Jwt, Mono<AbstractAuthenticationToken>> converter =
                GatewaySecurityConfig.jwtConverter(mode, LEGACY, beans.getBeanProvider(ReactiveTokenAccess.class));
        JwtReactiveAuthenticationManager manager = new JwtReactiveAuthenticationManager(GatewayStaffRouteMatrixTest::decode);
        manager.setJwtAuthenticationConverter(converter);
        return exchange -> Mono.just(manager);
    }

    private static AddAuthorizationHeaderFilter addAuthorizationHeaderFilter() {
        CookieService cookieService = new CookieService();
        ReflectionTestUtils.setField(cookieService, "cookieSameSite", "Lax");
        return new AddAuthorizationHeaderFilter(cookieService);
    }

    private static WsAwareAuthenticationEntryPoint entryPoint() {
        return new WsAwareAuthenticationEntryPoint(mock(GatewayTrafficMetrics.class));
    }

    /**
     * A person's token names the person and the tenant; a device's names its machine and no person. The forged one
     * says {@code STAFF} in both {@code roles} and {@code scope}, which only the off converter ever reads.
     */
    private static Mono<Jwt> decode(String token) {
        Jwt.Builder jwt = Jwt.withTokenValue(token).header("alg", "none")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).subject(token);
        if ("forged-staff-claim".equals(token)) {
            return Mono.just(jwt.claim("roles", List.of("STAFF")).claim("scope", "STAFF")
                    .claim("userId", token).claim("tenant_id", "tenant-a").build());
        }
        jwt.claim("roles", ROLES_CLAIM.get(token)).claim("scope", "openid");
        if ("device".equals(token)) {
            jwt.claim("machine_id", "machine-1");
        } else {
            jwt.claim("userId", token).claim("tenant_id", "tenant-a");
        }
        return Mono.just(jwt.build());
    }

    /** 200 when the request reached the route; otherwise the status the chain answered. */
    private static int call(WebFilterChainProxy proxy, String path, String caller) {
        MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.get(path);
        if ("api-key".equals(caller)) {
            request.header("X-API-Key", "ak_1234567890");
        } else if (!"anonymous".equals(caller)) {
            request.header("Authorization", "Bearer " + caller);
        }
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicBoolean reached = new AtomicBoolean();
        proxy.filter(exchange, ex -> {
            reached.set(true);
            return Mono.empty();
        }).block();
        HttpStatus status = (HttpStatus) exchange.getResponse().getStatusCode();
        return reached.get() ? 200 : (status == null ? 200 : status.value());
    }
}
