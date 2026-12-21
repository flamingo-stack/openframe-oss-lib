package com.openframe.gateway.security;

import com.openframe.gateway.config.ws.nats.NatsSubjectFilterProperties;
import com.openframe.gateway.security.access.AccessAwareJwtConverter;
import com.openframe.gateway.security.access.MeshCentralSessionAccess;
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
     * {@code openframe.access.mode}: off (default) is exactly {@link #reactiveJwtAuthenticationConverter()};
     * shadow and enforce need the resolver, so a gateway without it fails at startup.
     */
    @Bean(JWT_CONVERTER)
    public Converter<Jwt, Mono<AbstractAuthenticationToken>> gatewayJwtConverter(
            ReactiveJwtAuthenticationConverter reactiveJwtAuthenticationConverter,
            Environment environment,
            ObjectProvider<ReactiveTokenAccess> tokenAccess) {
        return jwtConverter(modeOf(environment), reactiveJwtAuthenticationConverter, tokenAccess);
    }

    static Converter<Jwt, Mono<AbstractAuthenticationToken>> jwtConverter(
            AccessMode mode, ReactiveJwtAuthenticationConverter legacy, ObjectProvider<ReactiveTokenAccess> tokenAccess) {
        if (mode == AccessMode.OFF) {
            return legacy;
        }
        return new AccessAwareJwtConverter(legacy, mode, tokenAccess.getObject());
    }

    /**
     * {@code /ws/tools/**}: Admin and Owner as today; in enforce every MeshCentral socket but the control channel
     * also needs Remote sessions Manage (design doc #55, section 5 "Gateway"). In shadow it resolves the caller's
     * access to log whom enforce would refuse, so it takes the resolver when there is one.
     */
    @Bean
    public MeshCentralSessionAccess meshCentralSessionAccess(
            Environment environment,
            ObjectProvider<ReactiveTokenAccess> tokenAccess) {
        return new MeshCentralSessionAccess(modeOf(environment), tokenAccess.getIfAvailable());
    }

    /**
     * {@code /api/**}, {@code /chat/**}, {@code /content/**} and NATS: Admin and Owner (and devices where they go
     * today) with the mode off or shadow; in enforce every person, since the services check each operation's
     * permission and the NATS subject filter scopes a person to their own subjects. NATS opens to every person only
     * while that filter is enabled and enforcing: observing, it relays what it would refuse, so a person would get the
     * shared NATS user unfiltered. A gateway without the filter's properties counts as not enforcing.
     */
    @Bean
    public StaffRouteAccess staffRouteAccess(Environment environment,
                                             ObjectProvider<NatsSubjectFilterProperties> natsSubjectFilterProperties) {
        NatsSubjectFilterProperties natsFilter = natsSubjectFilterProperties.getIfAvailable();
        boolean natsFilterEnforcing = natsFilter != null && natsFilter.isEnabled() && natsFilter.isEnforce();
        return new StaffRouteAccess(modeOf(environment), natsFilterEnforcing);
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
     * The gateway's path rules. {@code /tools/**} (the integrated-tools proxy: Fleet, MeshCentral and the rest) stays
     * Admin and Owner only in every mode: the proxy calls each tool with that tool's own admin credential, and nothing
     * behind the gateway checks a catalogue permission for the call, so letting a role below Admin through would hand it
     * the tool's full admin rights (design doc #55, section 6). It opens per permission only once the proxy maps each
     * call to an authority.
     */
    @Bean
    public SecurityWebFilterChain springSecurityFilterChain(
            ServerHttpSecurity http,
            ReactiveAuthenticationManagerResolver<ServerWebExchange> issuerResolver,
            AddAuthorizationHeaderFilter addAuthorizationHeaderFilter,
            WsAwareAuthenticationEntryPoint wsAwareAuthenticationEntryPoint,
            MeshCentralSessionAccess meshCentralSessionAccess,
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
                        // Admin only in every mode: see the method's javadoc
                        .pathMatchers(TOOLS_PREFIX + "/**").hasRole(ADMIN)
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

