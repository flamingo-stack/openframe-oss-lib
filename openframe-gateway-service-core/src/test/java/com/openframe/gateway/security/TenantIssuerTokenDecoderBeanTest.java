package com.openframe.gateway.security;

import com.openframe.gateway.security.revocation.RevokedKeyRegistry;
import com.openframe.gateway.security.tenant.IssuerUrlProvider;
import com.openframe.security.jwt.AgentTokenIssuers;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.JwtConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.ConversionService;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerReactiveAuthenticationManagerResolver;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import reactor.core.publisher.Mono;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TenantIssuerTokenDecoderBeanTest {

    private static final String SIGN_IN_FLAG = "openframe.features.client-sign-in.enabled";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(JwtAuthConfig.class, Collaborators.class)
            .withBean(ConfigurableApplicationContext.CONVERSION_SERVICE_BEAN_NAME, ConversionService.class,
                    ApplicationConversionService::getSharedInstance)
            .withPropertyValues(
                    "openframe.security.jwt.cache.expire-after=30m",
                    "openframe.security.jwt.cache.refresh-after=10m",
                    "openframe.security.jwt.cache.maximum-size=100");

    @Test
    void tenantIssuerTokenDecoder_signInFlagOn_beanExistsBesideTheBearerResolver() {
        // setup
        ApplicationContextRunner flagOn = contextRunner.withPropertyValues(SIGN_IN_FLAG + "=true");

        // execution
        flagOn.run(context ->
                // verifications
                assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(TenantIssuerTokenDecoder.class)
                        .hasSingleBean(JwtIssuerReactiveAuthenticationManagerResolver.class));
    }

    @Test
    void tenantIssuerTokenDecoder_signInFlagAbsent_noBeanAndTheBearerResolverAsToday() {
        // setup
        ApplicationContextRunner flagAbsent = contextRunner;

        // execution
        flagAbsent.run(context ->
                // verifications
                assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(TenantIssuerTokenDecoder.class)
                        .hasSingleBean(JwtIssuerReactiveAuthenticationManagerResolver.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "", "yes"})
    void tenantIssuerTokenDecoder_signInFlagNotTrue_noBeanAndTheBearerResolverAsToday(String flagValue) {
        // setup
        ApplicationContextRunner flagNotTrue = contextRunner.withPropertyValues(SIGN_IN_FLAG + "=" + flagValue);

        // execution
        flagNotTrue.run(context ->
                // verifications
                assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(TenantIssuerTokenDecoder.class)
                        .hasSingleBean(JwtIssuerReactiveAuthenticationManagerResolver.class));
    }

    @Configuration
    static class Collaborators {

        @Bean(GatewaySecurityConfig.JWT_CONVERTER)
        Converter<Jwt, Mono<AbstractAuthenticationToken>> gatewayJwtConverter() {
            return new ReactiveJwtAuthenticationConverter();
        }

        @Bean
        JwtConfig jwtConfig() {
            return mock(JwtConfig.class);
        }

        @Bean
        IssuerUrlProvider issuerUrlProvider() {
            return mock(IssuerUrlProvider.class);
        }

        @Bean
        RevokedKeyRegistry revokedKeyRegistry() {
            return new RevokedKeyRegistry(Duration.ofHours(1));
        }

        @Bean
        TokenRevocationChecker tokenRevocationChecker() {
            return new TokenRevocationChecker(null, null, null, false, Duration.ofSeconds(10), 100L);
        }

        @Bean
        AgentTokenIssuers agentTokenIssuers(JwtConfig jwtConfig) {
            return new AgentTokenIssuers(jwtConfig);
        }

        @Bean
        AgentTokenProperties agentTokenProperties() {
            return new AgentTokenProperties();
        }

        @Bean
        TenantKeyAuthentication tenantKeyAuthentication() {
            return mock(TenantKeyAuthentication.class);
        }
    }
}
