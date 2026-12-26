package com.openframe.api.config;

import com.openframe.security.authentication.AuthPrincipalArgumentResolver;
import com.openframe.security.authentication.SignedInPersonSource;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * Configuration for custom authentication argument resolvers.
 * Registers AuthPrincipalArgumentResolver to support @AuthenticationPrincipal AuthPrincipal.
 */
@Configuration
@RequiredArgsConstructor
public class AuthenticationConfig implements WebMvcConfigurer {

    private final ObjectProvider<SignedInPersonSource> signedInPersonSource;

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        AuthPrincipalArgumentResolver authPrincipalResolver = new AuthPrincipalArgumentResolver(signedInPersonSource);
        resolvers.add(authPrincipalResolver);
    }
} 