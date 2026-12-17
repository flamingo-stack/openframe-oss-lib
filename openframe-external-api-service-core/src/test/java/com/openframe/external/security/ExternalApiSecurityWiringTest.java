package com.openframe.external.security;

import com.openframe.access.AccessResolver;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.AccessMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.security.web.SecurityFilterChain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ExternalApiSecurityWiringTest {

    private final WebApplicationContextRunner contexts = new WebApplicationContextRunner()
            .withUserConfiguration(ExternalApiSecurityConfig.class)
            .withBean(TenantIdProvider.class, () -> mock(TenantIdProvider.class));

    @ParameterizedTest
    @ValueSource(strings = {"", "off", " OFF "})
    void off_loadsNoChainAtAll(String mode) {
        contexts.withPropertyValues(ExternalApiSecurityConfig.MODE_PROPERTY + "=" + mode)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(SecurityFilterChain.class);
                    assertThat(context).doesNotHaveBean("springSecurityFilterChain");
                });
    }

    @Test
    void unset_loadsNoChainAtAll() {
        contexts.run(context -> assertThat(context).doesNotHaveBean(SecurityFilterChain.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"shadow", "enforce"})
    void onWithoutAResolver_failsAtStartup(String mode) {
        contexts.withPropertyValues(ExternalApiSecurityConfig.MODE_PROPERTY + "=" + mode)
                .run(context -> assertThat(context).getFailure()
                        .hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"shadow", "enforce"})
    void onWithAResolver_hasTheChain(String mode) {
        contexts.withPropertyValues(ExternalApiSecurityConfig.MODE_PROPERTY + "=" + mode)
                .withBean(AccessResolver.class, () -> mock(AccessResolver.class))
                .run(context -> assertThat(context).hasSingleBean(SecurityFilterChain.class));
    }

    @Test
    void theFilter_neverRunsWithTheModeOff() {
        assertThatThrownBy(() -> new ApiKeyAccessFilter(AccessMode.OFF, mock(AccessResolver.class),
                mock(TenantIdProvider.class), new ApiKeyEntryPoint()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
