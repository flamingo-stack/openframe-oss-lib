package com.openframe.gateway.security.access;

import com.openframe.access.AccessAutoConfiguration;
import com.openframe.access.AccessCacheInvalidation;
import com.openframe.access.AccessResolver;
import com.openframe.data.reactive.repository.access.ReactiveRoleRepository;
import com.openframe.data.reactive.repository.user.ReactiveUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class GatewayAccessConfigurationTest {

    private final ApplicationContextRunner contexts = new ApplicationContextRunner()
            .withUserConfiguration(GatewayAccessConfiguration.class)
            .withConfiguration(AutoConfigurations.of(AccessAutoConfiguration.class))
            .withBean(ReactiveUserRepository.class, () -> mock(ReactiveUserRepository.class))
            .withBean(ReactiveRoleRepository.class, () -> mock(ReactiveRoleRepository.class));

    @ParameterizedTest
    @ValueSource(strings = {"off", "", "OFF"})
    void off_loadsNothing(String mode) {
        contexts.withPropertyValues("openframe.access.mode=" + mode)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ReactiveAccessResolver.class);
                    assertThat(context).doesNotHaveBean(ReactiveTokenAccess.class);
                    assertThat(context).doesNotHaveBean(AccessCacheInvalidation.class);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"shadow", "enforce"})
    void on_loadsTheReactiveResolverAndNeverTheServletOne(String mode) {
        contexts.withPropertyValues("openframe.access.mode=" + mode)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ReactiveTokenAccess.class);
                    assertThat(context).hasSingleBean(AccessCacheInvalidation.class);
                    assertThat(context).doesNotHaveBean(AccessResolver.class);
                    assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);
                });
    }

    @Test
    void theServletResolversRepositories_areNotOnTheGatewaysClasspath() {
        assertThat(isPresent("com.openframe.data.repository.user.UserRepository")).isFalse();
        assertThat(isPresent("com.mongodb.client.MongoClient")).isFalse();
    }

    private static boolean isPresent(String className) {
        try {
            Class.forName(className, false, GatewayAccessConfigurationTest.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException absent) {
            return false;
        }
    }

    /**
     * As the gateway applications load it: by component scan, which registers the nested Redis configuration on its
     * own, outside the outer class's mode condition. With the mode off and Redis on, it must add nothing either.
     */
    @ParameterizedTest
    @ValueSource(strings = {"off", ""})
    void off_scannedWithRedisOn_loadsNothing(String mode) {
        new ApplicationContextRunner()
                .withUserConfiguration(ScannedLikeTheGateway.class)
                .withBean(ReactiveUserRepository.class, () -> mock(ReactiveUserRepository.class))
                .withBean(ReactiveRoleRepository.class, () -> mock(ReactiveRoleRepository.class))
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                .withPropertyValues("openframe.access.mode=" + mode, "spring.redis.enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(AccessCacheInvalidation.class);
                    assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);
                });
    }

    /** The access package the way {@code scanBasePackages = "com.openframe.gateway"} finds it. */
    @Configuration(proxyBeanMethods = false)
    @ComponentScan(basePackageClasses = GatewayAccessConfiguration.class, useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = "com\\.openframe\\.gateway\\.security\\.access\\.GatewayAccessConfiguration.*"))
    static class ScannedLikeTheGateway {
    }

    /** The listener container subscribes on start; against a mock connection factory that start is what fails. */
    @Test
    void withRedisOn_listensForEvictions() {
        contexts.withPropertyValues("openframe.access.mode=shadow", "spring.redis.enabled=true")
                .withBean(org.springframework.data.redis.connection.RedisConnectionFactory.class,
                        () -> mock(org.springframework.data.redis.connection.RedisConnectionFactory.class))
                .run(context -> assertThat(context).getFailure()
                        .hasMessageContaining("gatewayAccessInvalidationListenerContainer"));
    }
}
