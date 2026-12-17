package com.openframe.gatewayauth;

import com.openframe.security.access.AccessMode;
import com.openframe.security.access.TokenAccessResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AccessModeWiringTest {

    @Test
    void off_isTodaysConverterAndNeedsNoResolver() {
        assertThat(GatewayAuthSecurityConfig.authenticationConverter(AccessMode.OFF, noResolver()))
                .isInstanceOf(JwtAuthenticationConverter.class);
    }

    @ParameterizedTest
    @EnumSource(value = AccessMode.class, names = {"SHADOW", "ENFORCE"})
    void onWithoutAResolver_failsAtStartupInsteadOfKeepingTodaysRights(AccessMode mode) {
        assertThatThrownBy(() -> GatewayAuthSecurityConfig.authenticationConverter(mode, noResolver()))
                .isInstanceOf(NoSuchBeanDefinitionException.class);
    }

    @ParameterizedTest
    @EnumSource(value = AccessMode.class, names = {"SHADOW", "ENFORCE"})
    void onWithAResolver_usesIt(AccessMode mode) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("tokenAccessResolver", mock(TokenAccessResolver.class));

        ObjectProvider<TokenAccessResolver> resolver = beans.getBeanProvider(TokenAccessResolver.class);

        assertThat(GatewayAuthSecurityConfig.authenticationConverter(mode, resolver))
                .isInstanceOf(AccessTokenConverter.class);
    }

    private static ObjectProvider<TokenAccessResolver> noResolver() {
        return new StaticListableBeanFactory().getBeanProvider(TokenAccessResolver.class);
    }
}
