package com.openframe.gatewayauth;

import com.openframe.security.access.AccessSecurityConfiguration;
import com.openframe.security.jwt.GatewayVerifiedJwtDecoder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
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

    private static final String ROLES_CLAIM = "roles";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth
                .anyRequest().permitAll()
            )
            .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt
                .decoder(new GatewayVerifiedJwtDecoder())
                .jwtAuthenticationConverter(jwtAuthenticationConverter())))
            .build();
    }

    private static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter roleAuthorities = new JwtGrantedAuthoritiesConverter();
        roleAuthorities.setAuthoritiesClaimName(ROLES_CLAIM);
        roleAuthorities.setAuthorityPrefix("");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(
            new DelegatingJwtGrantedAuthoritiesConverter(new JwtGrantedAuthoritiesConverter(), roleAuthorities));
        return converter;
    }
}
