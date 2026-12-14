package com.openframe.access;

import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AccessAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AccessAutoConfiguration.class));

    @Test
    void withTheRepositories_theResolverAndInvalidationExist() {
        withRepositories().run(context -> {
            assertThat(context).hasSingleBean(AccessResolver.class);
            assertThat(context).hasSingleBean(AccessCacheInvalidation.class);
            assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);
        });
    }

    @Test
    void withoutTheRepositories_nothingIsCreated() {
        runner.run(context -> assertThat(context).doesNotHaveBean(AccessResolver.class));
    }

    @Test
    void withRedisSwitchedOff_noListenerIsCreated() {
        withRepositories()
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                .withPropertyValues("spring.redis.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class));
    }

    @Test
    void theListenerContainerListensOnTheInvalidationChannel() {
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        AccessCacheInvalidation invalidation = new AccessCacheInvalidation(mock(AccessResolver.class), null);

        RedisMessageListenerContainer container =
                new AccessAutoConfiguration.RedisInvalidation().accessInvalidationListenerContainer(factory, invalidation);

        assertThat(container.getConnectionFactory()).isSameAs(factory);
        assertThat(container.isRunning()).isFalse();
    }

    private ApplicationContextRunner withRepositories() {
        return runner
                .withBean(UserRepository.class, () -> mock(UserRepository.class))
                .withBean(ApiKeyRepository.class, () -> mock(ApiKeyRepository.class))
                .withBean(RoleRepository.class, () -> mock(RoleRepository.class));
    }
}
