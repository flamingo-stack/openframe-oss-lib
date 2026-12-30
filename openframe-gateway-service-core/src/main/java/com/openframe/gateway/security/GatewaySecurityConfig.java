package com.openframe.gateway.security;

import com.openframe.core.fleet.FleetEndpointMatcher;
import com.openframe.gateway.config.ws.MeshControlCommandProperties;
import com.openframe.gateway.config.ws.nats.NatsSubjectFilterProperties;
import com.openframe.gateway.security.access.AccessAwareJwtConverter;
import com.openframe.gateway.security.access.AccessModes;
import com.openframe.gateway.security.access.FleetToolAccess;
import com.openframe.gateway.security.access.MeshCentralSessionAccess;
import com.openframe.gateway.security.access.MeshCentralToolAccess;
import com.openframe.gateway.security.access.ReactiveTokenAccess;
import com.openframe.gateway.security.access.StaffRouteAccess;
import com.openframe.gateway.security.filter.AddAuthorizationHeaderFilter;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessModeOnCondition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Mono;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementServerProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.ReactiveAuthenticationManagerResolver;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity.CorsSpec;
import org.springframework.security.config.web.server.ServerHttpSecurity.CsrfSpec;
import org.springframework.security.config.web.server.ServerHttpSecurity.FormLoginSpec;
import org.springframework.security.config.web.server.ServerHttpSecurity.HttpBasicSpec;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.core.annotation.Order;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import org.springframework.web.filter.reactive.ServerWebExchangeContextFilter;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;

import static com.openframe.gateway.config.ws.WebSocketGatewayConfig.NATS_API_WS_ENDPOINT_PATH;
import static com.openframe.gateway.config.ws.WebSocketGatewayConfig.NATS_WS_ENDPOINT_PATH;
import static com.openframe.gateway.security.PathConstants.*;

@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@Configuration
@EnableWebFluxSecurity
@EnableConfigurationProperties({ManagementServerProperties.class, ServerProperties.class})
@RequiredArgsConstructor
@Slf4j
public class GatewaySecurityConfig {

    /** The converter every token authentication manager uses: today's, or today's with the resolved access. */
    public static final String JWT_CONVERTER = "gatewayJwtConverter";

    /** The role the console's paths need today ({@code hasRole}, so {@code ROLE_ADMIN}). */
    public static final String ADMIN = "ADMIN";
    /** The role a device's paths need ({@code hasRole}, so {@code ROLE_AGENT}). */
    public static final String AGENT = "AGENT";

    @Bean
    public ReactiveJwtAuthenticationConverter reactiveJwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter rolesConverter = new JwtGrantedAuthoritiesConverter();
        rolesConverter.setAuthoritiesClaimName("roles");
        rolesConverter.setAuthorityPrefix("ROLE_");

        JwtGrantedAuthoritiesConverter scopesConverter = new JwtGrantedAuthoritiesConverter();
        scopesConverter.setAuthoritiesClaimName("scope");
        scopesConverter.setAuthorityPrefix("SCOPE_");

        ReactiveJwtAuthenticationConverter jwtAuthenticationConverter = new ReactiveJwtAuthenticationConverter();

        jwtAuthenticationConverter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Flux<GrantedAuthority> roles = Flux.fromIterable(rolesConverter.convert(jwt));
            Flux<GrantedAuthority> scopes = Flux.fromIterable(scopesConverter.convert(jwt));
            return Flux.concat(roles, scopes);
        });

        jwtAuthenticationConverter.setPrincipalClaimName("sub");

        return jwtAuthenticationConverter;
    }

    /**
     * The access mode of each request: {@code openframe.access.mode}, or the tenant's own entry in
     * {@code openframe.access.tenant-modes}, e.g.
     * <pre>
     * openframe:
     *   access:
     *     mode: "shadow"
     *     tenant-modes:
     *       "tenant-5170-44": "enforce"
     * </pre>
     * keyed by the tenant namespace the shared gateway routes the request to ({@link AccessModes}).
     */
    @Bean
    public AccessModes accessModes(Environment environment) {
        return AccessModes.of(environment);
    }

    /**
     * Puts the exchange in the Reactor context before security runs, so the token converter, which sees only the
     * token, can read the request's tenant and so its mode.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public ServerWebExchangeContextFilter accessModeExchangeContextFilter() {
        return new ServerWebExchangeContextFilter();
    }

    /**
     * With every request off (the default) this is exactly {@link #reactiveJwtAuthenticationConverter()}; as soon as
     * the global mode or a tenant's is shadow or enforce it needs the resolver, so a gateway without it fails at
     * startup, and each request is converted in its own mode.
     */
    @Bean(JWT_CONVERTER)
    public Converter<Jwt, Mono<AbstractAuthenticationToken>> gatewayJwtConverter(
            ReactiveJwtAuthenticationConverter reactiveJwtAuthenticationConverter,
            AccessModes accessModes,
            ObjectProvider<ReactiveTokenAccess> tokenAccess) {
        return jwtConverter(accessModes, reactiveJwtAuthenticationConverter, tokenAccess);
    }

    static Converter<Jwt, Mono<AbstractAuthenticationToken>> jwtConverter(
            AccessMode mode, ReactiveJwtAuthenticationConverter legacy, ObjectProvider<ReactiveTokenAccess> tokenAccess) {
        return jwtConverter(AccessModes.global(mode), legacy, tokenAccess);
    }

    static Converter<Jwt, Mono<AbstractAuthenticationToken>> jwtConverter(
            AccessModes modes, ReactiveJwtAuthenticationConverter legacy, ObjectProvider<ReactiveTokenAccess> tokenAccess) {
        if (modes.allOff()) {
            return legacy;
        }
        return new AccessAwareJwtConverter(legacy, modes, tokenAccess.getObject());
    }

    /**
     * {@code /ws/tools/**}: Admin and Owner as today; in enforce MeshCentral's sockets follow Remote sessions Manage
     * instead (a session needs it; the control channel takes it or {@code ROLE_ADMIN}, the permission only while the
     * control command allowlist is enabled and enforcing), every other tool socket stays Admin and Owner (design doc
     * #55, section 5 "Gateway"; CU-17tkuw6jdu1). In shadow it resolves the caller's access to log whom enforce would
     * refuse, so it takes the resolver when there is one. A gateway without the allowlist's properties counts as not
     * enforcing it.
     */
    @Bean
    public MeshCentralSessionAccess meshCentralSessionAccess(
            AccessModes accessModes,
            ObjectProvider<ReactiveTokenAccess> tokenAccess,
            ObjectProvider<MeshControlCommandProperties> meshControlCommandProperties) {
        return new MeshCentralSessionAccess(accessModes, tokenAccess.getIfAvailable(),
                isEnforcing(meshControlCommandProperties.getIfAvailable()));
    }

    /** Whether the control command allowlist drops what it does not allow; none at all counts as not enforcing. */
    static boolean isEnforcing(MeshControlCommandProperties controlFilter) {
        return controlFilter != null && controlFilter.isEnabled() && controlFilter.isEnforce();
    }

    /**
     * {@code /tools/**}: Admin and Owner in every mode, but for the MeshCentral device status read the remote-session
     * pages make, which in enforce also takes Remote sessions Manage (CU-17tkuw6jdu1).
     */
    @Bean
    public MeshCentralToolAccess meshCentralToolAccess(AccessModes accessModes) {
        return new MeshCentralToolAccess(accessModes);
    }

    /**
     * {@code /tools/fleetmdm-server/**}: Admin and Owner with the mode off or shadow; in enforce each Fleet call follows
     * the permission it maps to (hosts: Devices, policies, queries and labels: Monitoring; CU-17tkuw6b737), anything
     * unmapped stays Admin and Owner. In shadow it resolves the caller's access to log whom enforce would answer
     * otherwise, so it takes the resolver when there is one.
     */
    @Bean
    public FleetToolAccess fleetToolAccess(AccessModes accessModes, ObjectProvider<ReactiveTokenAccess> tokenAccess) {
        return new FleetToolAccess(accessModes, tokenAccess.getIfAvailable());
    }

    /**
     * {@code /api/**}, {@code /chat/**}, {@code /content/**} and NATS: Admin and Owner (and devices where they go
     * today) with the mode off or shadow; in enforce every person, since the services check each operation's
     * permission and the NATS subject filter scopes a person to their own subjects. NATS opens to every person only
     * while that filter is enabled and enforcing: observing, it relays what it would refuse, so a person would get the
     * shared NATS user unfiltered. A gateway without the filter's properties counts as not enforcing.
     */
    @Bean
    public StaffRouteAccess staffRouteAccess(AccessModes accessModes,
                                             ObjectProvider<NatsSubjectFilterProperties> natsSubjectFilterProperties) {
        NatsSubjectFilterProperties natsFilter = natsSubjectFilterProperties.getIfAvailable();
        boolean natsFilterEnforcing = natsFilter != null && natsFilter.isEnabled() && natsFilter.isEnforce();
        return new StaffRouteAccess(accessModes, natsFilterEnforcing);
    }

    /**
     * {@code openframe.access.mode} as every service reads it: {@link AccessMode#parse}, where a missing or blank value
     * is off, so no bean repeats a default of its own.
     */
    static AccessMode modeOf(Environment environment) {
        return AccessMode.parse(environment.getProperty(AccessModeOnCondition.MODE_PROPERTY));
    }

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @ConditionalOnProperty(name = "openframe.gateway.security.auth-skip-paths")
    public SecurityWebFilterChain authSkipFilterChain(
            ServerHttpSecurity http,
            @Value("${openframe.gateway.security.auth-skip-paths}") String[] authSkipPaths
    ) {
        log.info("Auth-skip gateway paths (upstream-authenticated proxies): {}", (Object) authSkipPaths);
        return http
                .securityMatcher(ServerWebExchangeMatchers.pathMatchers(authSkipPaths))
                .csrf(CsrfSpec::disable)
                .cors(CorsSpec::disable)
                .httpBasic(HttpBasicSpec::disable)
                .formLogin(FormLoginSpec::disable)
                .authorizeExchange(exchanges -> exchanges.anyExchange().permitAll())
                .build();
    }

    /**
     * The gateway's path rules. {@code /tools/**} and {@code /ws/tools/**} (the integrated-tools proxy: Fleet,
     * MeshCentral and the rest) stay Admin and Owner only in every mode: the proxy calls each tool with that tool's own
     * admin credential, and nothing behind the gateway checks a catalogue permission for the call, so letting a role
     * below Admin through would hand it the tool's full admin rights (design doc #55, section 6). It opens per
     * permission only where the gateway maps the call to an authority itself. So far that is MeshCentral's remote
     * sessions in enforce (CU-17tkuw6jdu1): its session sockets and, while the gateway's control command allowlist
     * enforces, its control channel ({@link MeshCentralSessionAccess})
     * and the device status read the remote-session pages make ({@link MeshCentralToolAccess}) follow Remote sessions
     * Manage. Nothing ties the device to the caller's customers there yet, so a role limited to some customers reaches
     * every device's remote session (accepted gap, CU-17tkuw6jdu2). The other is Fleet's browser proxy in enforce
     * ({@link FleetToolAccess}, CU-17tkuw6b737): hosts follow Devices, policies, queries and labels follow Monitoring,
     * View to read and Manage to write, and the endpoint allowlist still bounds what the proxy forwards at all. Fleet's
     * sockets and every other tool stay Admin only.
     */
    @Bean
    public SecurityWebFilterChain springSecurityFilterChain(
            ServerHttpSecurity http,
            ReactiveAuthenticationManagerResolver<ServerWebExchange> issuerResolver,
            AddAuthorizationHeaderFilter addAuthorizationHeaderFilter,
            WsAwareAuthenticationEntryPoint wsAwareAuthenticationEntryPoint,
            MeshCentralSessionAccess meshCentralSessionAccess,
            MeshCentralToolAccess meshCentralToolAccess,
            FleetToolAccess fleetToolAccess,
            StaffRouteAccess staffRouteAccess
    ) {
        return http
                .csrf(CsrfSpec::disable)
                .cors(CorsSpec::disable)
                .httpBasic(HttpBasicSpec::disable)
                .formLogin(FormLoginSpec::disable)
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationManagerResolver(issuerResolver)
                        // default entry point rejects silently; this one logs/counts WS upgrade rejects
                        .authenticationEntryPoint(wsAwareAuthenticationEntryPoint)
                )
                .addFilterBefore(addAuthorizationHeaderFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(HttpMethod.OPTIONS,    "/**").permitAll()
                        .pathMatchers(
                                CLIENTS_PREFIX + "/metrics/**",
                                CLIENTS_PREFIX + "/api/agents/register",
                                CLIENTS_PREFIX + "/api/agents/register/check",
                                CLIENTS_PREFIX + "/api/agents/reinstall",
                                CLIENTS_PREFIX + "/api/agents/uninstall",
                                CLIENTS_PREFIX + "/api/installer/ticket",
                                CLIENTS_PREFIX + "/api/release-version",
                                CLIENTS_PREFIX + "/oauth/token"
                        ).permitAll()
                        .pathMatchers(HttpMethod.GET, INSTALLER_FILE_PATH, INSTALLER_FILE_INFO_PATH).permitAll()
                        .pathMatchers(API_PREFIX + "/**").access(staffRouteAccess.staff())
                        .pathMatchers(TOOLS_PREFIX + "/agent/**").hasRole(AGENT)
                        .pathMatchers(WS_TOOLS_PREFIX + "/agent/**").hasRole(AGENT)
                        .pathMatchers(NATS_WS_ENDPOINT_PATH).access(staffRouteAccess.nats())
                        .pathMatchers(NATS_API_WS_ENDPOINT_PATH).access(staffRouteAccess.nats())
                        .pathMatchers(CHAT_PREFIX + "/**").access(staffRouteAccess.staffOrDevice())
                        .pathMatchers(CONTENT_PREFIX + "/**").access(staffRouteAccess.staffOrDevice())
                        .pathMatchers(CLIENTS_PREFIX + "/**").hasRole(AGENT)
                        // Admin only with the mode off or shadow; in enforce Fleet follows the role: see the method's javadoc
                        .pathMatchers(TOOLS_PREFIX + "/" + FleetEndpointMatcher.FLEET_TOOL_ID + "/**").access(fleetToolAccess)
                        // Admin only in every mode, but MeshCentral's remote sessions in enforce: see the method's javadoc
                        .pathMatchers(TOOLS_PREFIX + "/**").access(meshCentralToolAccess)
                        .pathMatchers(WS_TOOLS_PREFIX + "/**").access(meshCentralSessionAccess)
                        .pathMatchers("/**").permitAll()
                )
                .build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}

