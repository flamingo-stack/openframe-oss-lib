package com.openframe.gatewayauth;

import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessSecurityConfiguration;
import com.openframe.security.access.TokenAccessResolver;
import com.openframe.security.jwt.GatewayVerifiedJwtDecoder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.DelegatingJwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Servlet security for services behind the gateway: the gateway-verified JWT, method security, and the access
 * role hierarchy ({@link AccessSecurityConfiguration}), imported here because api, ai-agent and external-api do
 * not scan {@code com.openframe.security}.
 */
@Configuration
@ConditionalOnClass(HttpSecurity.class)
@EnableWebSecurity
@EnableMethodSecurity
@Import({AccessDeniedExceptionHandler.class, AccessSecurityConfiguration.class})
public class GatewayAuthSecurityConfig {

    /** {@code off} (default), {@code shadow} or {@code enforce}: see {@link AccessMode}. */
    public static final String MODE_PROPERTY = "openframe.access.mode";

    private static final String ROLES_CLAIM = "roles";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   @Value("${" + MODE_PROPERTY + ":off}") String mode,
                                                   ObjectProvider<TokenAccessResolver> accessResolver)
            throws Exception {
        Converter<Jwt, AbstractAuthenticationToken> converter =
            authenticationConverter(AccessMode.parse(mode), accessResolver);
        return http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth
                .anyRequest().permitAll()
            )
            .oauth2ResourceServer(oauth2 -> oauth2
                .authenticationEntryPoint(new AccessAwareEntryPoint())
                .jwt(jwt -> jwt
                    .decoder(new GatewayVerifiedJwtDecoder())
                    .jwtAuthenticationConverter(converter)))
            .build();
    }

    /**
     * Today's converter when the mode is off; otherwise the resolver must exist, so a service whose resolver did
     * not load fails at startup instead of silently keeping today's rights.
     */
    static Converter<Jwt, AbstractAuthenticationToken> authenticationConverter(
            AccessMode mode, ObjectProvider<TokenAccessResolver> accessResolver) {
        JwtAuthenticationConverter legacy = legacyConverter();
        if (mode == AccessMode.OFF) {
            return legacy;
        }
        return new AccessTokenConverter(legacy, mode, accessResolver.getObject());
    }

    /** The token's scopes as {@code SCOPE_*} and its {@code roles} claim as bare authorities. */
    private static JwtAuthenticationConverter legacyConverter() {
        JwtGrantedAuthoritiesConverter roleAuthorities = new JwtGrantedAuthoritiesConverter();
        roleAuthorities.setAuthoritiesClaimName(ROLES_CLAIM);
        roleAuthorities.setAuthorityPrefix("");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(
            new DelegatingJwtGrantedAuthoritiesConverter(new JwtGrantedAuthoritiesConverter(), roleAuthorities));
        return converter;
    }
}
