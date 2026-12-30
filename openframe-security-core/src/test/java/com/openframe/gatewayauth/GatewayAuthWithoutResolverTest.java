package com.openframe.gatewayauth;

import com.openframe.security.access.TokenAccessResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.security.web.SecurityFilterChain;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A servlet service without {@code openframe-access} (no {@link TokenAccessResolver} bean), as insight is: it starts
 * with the mode unset or off, and refuses to start with shadow or enforce, by design.
 */
class GatewayAuthWithoutResolverTest {

    private final WebApplicationContextRunner contexts = new WebApplicationContextRunner()
            .withUserConfiguration(GatewayAuthSecurityConfig.class);

    @Test
    void modeUnset_startsWithTodaysChain() {
        contexts.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SecurityFilterChain.class);
            assertThat(context).doesNotHaveBean(TokenAccessResolver.class);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "OFF", " off ", ""})
    void modeOff_startsWithTodaysChain(String mode) {
        contexts.withPropertyValues(GatewayAuthSecurityConfig.MODE_PROPERTY + "=" + mode)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SecurityFilterChain.class);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"shadow", "enforce"})
    void modeOn_failsAtStartupNamingTheMissingResolver(String mode) {
        contexts.withPropertyValues(GatewayAuthSecurityConfig.MODE_PROPERTY + "=" + mode)
                .run(context -> assertThat(context).getFailure()
                        .hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class)
                        .rootCause().hasMessageContaining(TokenAccessResolver.class.getName()));
    }
}
