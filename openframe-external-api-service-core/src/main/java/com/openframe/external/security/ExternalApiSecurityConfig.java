package com.openframe.external.security;

import com.openframe.access.AccessResolver;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.gatewayauth.AccessDeniedExceptionHandler;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.AccessModeEnforceCondition;
import com.openframe.security.access.AccessModeOnCondition;
import com.openframe.security.access.AccessSecurityConfiguration;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

import java.util.EnumSet;

/**
 * The External API's security chain, built from the API key ({@link ApiKeyAccessFilter}). Loaded only when
 * {@code openframe.access.mode} is {@code shadow} or {@code enforce}: with it off the service has no chain at all,
 * exactly as before. With it on the resolver must exist, so a service that did not load it fails at startup. Method
 * security runs in {@code enforce} only ({@link EnforcedOperations}): {@code shadow} sets no authentication, so it
 * must not check any annotation either.
 */
@Configuration(proxyBeanMethods = false)
@Conditional(AccessModeOnCondition.class)
@EnableWebSecurity
public class ExternalApiSecurityConfig {

    /** The same switch as every other service: {@code off} (default), {@code shadow} or {@code enforce}. */
    public static final String MODE_PROPERTY = AccessModeOnCondition.MODE_PROPERTY;

    /** Where Spring Boot puts the security filter when its own security auto-configuration is present. */
    static final int SECURITY_FILTER_ORDER = -100;

    private static final String SECURITY_FILTER_CHAIN = "springSecurityFilterChain";

    @Bean
    SecurityFilterChain externalApiSecurityFilterChain(HttpSecurity http,
                                                       @Value("${" + MODE_PROPERTY + "}") String mode,
                                                       ObjectProvider<AccessResolver> accessResolver,
                                                       TenantIdProvider tenantIdProvider) throws Exception {
        AccessMode accessMode = AccessMode.parse(mode);
        ApiKeyEntryPoint entryPoint = new ApiKeyEntryPoint();
        ApiKeyAccessFilter apiKeyFilter =
                new ApiKeyAccessFilter(accessMode, accessResolver.getObject(), tenantIdProvider, entryPoint);
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(entryPoint))
                .addFilterBefore(apiKeyFilter, AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(requests -> keyOnlyInEnforce(requests, accessMode))
                .build();
    }

    /**
     * The chain's servlet filter, registered as Spring Boot registers it; this service brings Spring Security
     * without Boot's security auto-configuration, which would add a default login chain.
     */
    @Bean
    DelegatingFilterProxyRegistrationBean externalApiSecurityFilterRegistration() {
        DelegatingFilterProxyRegistrationBean registration =
                new DelegatingFilterProxyRegistrationBean(SECURITY_FILTER_CHAIN);
        registration.setOrder(SECURITY_FILTER_ORDER);
        registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR));
        return registration;
    }

    /**
     * The annotations on operations ({@code @RequiresPermission}, ...), the access role hierarchy, and a refusal
     * answered 403 ({@link AccessDeniedExceptionHandler}) rather than the catch-all handler's 500; enforce only.
     */
    @Configuration(proxyBeanMethods = false)
    @Conditional(AccessModeEnforceCondition.class)
    @EnableMethodSecurity
    @Import({AccessSecurityConfiguration.class, AccessDeniedExceptionHandler.class})
    static class EnforcedOperations {
    }

    /** In enforce, the API and the tool passthrough need a key; in shadow nothing is refused. */
    private static void keyOnlyInEnforce(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry requests,
            AccessMode mode) {
        if (mode == AccessMode.ENFORCE) {
            requests.requestMatchers(ExternalApiPaths.KEY_ONLY).authenticated();
        }
        requests.anyRequest().permitAll();
    }
}
