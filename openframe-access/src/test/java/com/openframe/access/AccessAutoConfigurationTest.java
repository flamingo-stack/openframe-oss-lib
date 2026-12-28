package com.openframe.access;

import com.openframe.data.config.MongoSyncConfig;
import com.openframe.data.mongo.CustomerScopeProvider;
import com.openframe.core.access.RunsAsSystem;
import com.openframe.core.access.SystemJob;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.scheduling.annotation.Scheduled;
import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.TokenAccessResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoExceptionTranslator;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccessAutoConfigurationTest {

    private static final String FLAG_ON = "openframe.access.mode=enforce";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AccessAutoConfiguration.class))
            .withPropertyValues(FLAG_ON);

    @Test
    void withTheRepositories_theResolverAndInvalidationExist() {
        withRepositories().run(context -> {
            assertThat(context).hasSingleBean(AccessResolver.class);
            assertThat(context).hasSingleBean(AccessCacheInvalidation.class);
            assertThat(context).hasSingleBean(TokenAccessResolver.class);
            assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);
        });
    }

    /** A service that component-scans {@code com.openframe} registers the nested Redis configuration on its own. */
    @Test
    void modeOff_redisInvalidationScannedOnItsOwnWithRedisOn_loadsNothing() {
        new ApplicationContextRunner()
                .withUserConfiguration(AccessAutoConfiguration.RedisInvalidation.class)
                .withPropertyValues("spring.redis.enabled=true")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(AccessChangePublisher.class);
                    assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);
                });
    }

    @Test
    void inEnforceMode_theCustomerScopeProviderExists() {
        withRepositories().run(context -> assertThat(context).hasSingleBean(CustomerScopeProvider.class));
    }

    @Test
    void inEnforceMode_scheduledAndMarkedMethodsRunAsSystemJobs() {
        withRepositories().withUserConfiguration(AspectProxies.class).withBean(BackgroundJob.class).run(context -> {
            BackgroundJob job = context.getBean(BackgroundJob.class);
            assertThat(context).hasSingleBean(SystemEntryPoints.class);
            assertThat(job.scheduled()).isTrue();
            assertThat(job.marked()).isTrue();
            assertThat(job.plain()).isFalse();
        });
    }

    @Test
    void inShadowMode_noSystemEntryPointsExist() {
        withRepositories().withPropertyValues("openframe.access.mode=shadow")
                .run(context -> assertThat(context).doesNotHaveBean(SystemEntryPoints.class));
    }

    @Test
    void missingCallerSetToLog_onlyLogs() {
        withRepositories().withPropertyValues("openframe.access.customer-scope.missing-caller=log").run(context -> {
            SecurityContextCustomerScope provider = (SecurityContextCustomerScope) context.getBean(CustomerScopeProvider.class);
            provider.markReady();
            assertThat(provider.restriction()).isEmpty();
        });
    }

    @Test
    void missingCallerByDefault_fails() {
        withRepositories().run(context -> {
            SecurityContextCustomerScope provider = (SecurityContextCustomerScope) context.getBean(CustomerScopeProvider.class);
            provider.markReady();
            assertThatThrownBy(provider::restriction).isInstanceOf(IllegalStateException.class);
        });
    }

    /** Turns on the aspect proxies, as Spring Boot does in a service with AspectJ on the classpath. */
    @Configuration(proxyBeanMethods = false)
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    static class AspectProxies {
    }

    /** Answers whether each kind of entry point runs as a system job. */
    static class BackgroundJob {

        @Scheduled(fixedDelay = 3_600_000)
        public boolean scheduled() {
            return SystemJob.isRunning();
        }

        @RunsAsSystem("test job")
        public boolean marked() {
            return SystemJob.isRunning();
        }

        public boolean plain() {
            return SystemJob.isRunning();
        }
    }

    @Test
    void inShadowMode_noCustomerScopeProviderExists() {
        withRepositories().withPropertyValues("openframe.access.mode=shadow")
                .run(context -> assertThat(context).doesNotHaveBean(CustomerScopeProvider.class));
    }

    @Test
    void inShadowMode_theTokenAccessExists() {
        withRepositories().withPropertyValues("openframe.access.mode=shadow")
                .run(context -> assertThat(context).hasSingleBean(TokenAccessResolver.class));
    }

    @Test
    void withoutAMode_nothingIsCreated() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AccessAutoConfiguration.class))
                .withBean(UserRepository.class, () -> mock(UserRepository.class))
                .withBean(ApiKeyRepository.class, () -> mock(ApiKeyRepository.class))
                .withBean(RoleRepository.class, () -> mock(RoleRepository.class))
                .run(context -> assertThat(context).doesNotHaveBean(AccessResolver.class));
    }

    @Test
    void withTheModeOff_nothingIsCreated() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AccessAutoConfiguration.class))
                .withBean(UserRepository.class, () -> mock(UserRepository.class))
                .withBean(ApiKeyRepository.class, () -> mock(ApiKeyRepository.class))
                .withBean(RoleRepository.class, () -> mock(RoleRepository.class))
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                .withPropertyValues("spring.redis.enabled=true", "openframe.access.mode=Off")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(AccessResolver.class);
                    assertThat(context).doesNotHaveBean(TokenAccessResolver.class);
                    assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);
                });
    }

    @Test
    void withTheRepositoriesFromTheMongoAutoConfiguration_theResolverExists() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AccessAutoConfiguration.class, MongoSyncConfig.class))
                .withBean("mongoTemplate", MongoTemplate.class, AccessAutoConfigurationTest::mongoTemplateWithoutAServer)
                .withPropertyValues("spring.data.mongodb.enabled=true", FLAG_ON)
                .run(context -> {
                    assertThat(context).hasSingleBean(RoleRepository.class);
                    assertThat(context).hasSingleBean(AccessResolver.class);
                });
    }

    @Test
    void withoutTheRepositories_nothingIsCreated() {
        runner.run(context -> assertThat(context).doesNotHaveBean(AccessResolver.class));
    }

    @Test
    void withRedisSwitchedOff_invalidationIsLocalOnly() {
        withRepositories()
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withPropertyValues("spring.redis.enabled=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(AccessCacheInvalidation.class);
                    assertThat(context).doesNotHaveBean(AccessChangePublisher.class);
                    assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);
                    assertThatCode(() -> context.getBean(AccessCacheInvalidation.class).tenantChanged("tenant-a"))
                            .doesNotThrowAnyException();
                });
    }

    @Test
    void withRedisSwitchedOn_changesArePublishedOverRedis() {
        withRepositories()
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
                .withBean(BeanPostProcessor.class, AccessAutoConfigurationTest::doNotStartListeners)
                .withPropertyValues("spring.redis.enabled=true")
                .run(context -> {
                    assertThat(context.getBean(AccessChangePublisher.class)).isInstanceOf(RedisAccessChangePublisher.class);
                    assertThat(context).hasSingleBean(RedisMessageListenerContainer.class);
                });
    }

    @Test
    void theListenerContainerListensOnTheInvalidationChannel() {
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        AccessCacheInvalidation invalidation =
                new AccessCacheInvalidation(mock(AccessResolver.class), AccessChangePublisher.LOCAL_ONLY);

        RedisMessageListenerContainer container =
                new AccessAutoConfiguration.RedisInvalidation().accessInvalidationListenerContainer(factory, invalidation);

        assertThat(container.getConnectionFactory()).isSameAs(factory);
        assertThat(container.isRunning()).isFalse();
    }

    @Test
    void theListenerIsSubscribedToTheInvalidationChannel() {
        RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
        AccessCacheInvalidation invalidation =
                new AccessCacheInvalidation(mock(AccessResolver.class), AccessChangePublisher.LOCAL_ONLY);

        AccessAutoConfiguration.RedisInvalidation.listenOnChannel(container, invalidation);

        verify(container).addMessageListener(any(RedisAccessChangeListener.class),
                eq(new ChannelTopic(RedisAccessChangePublisher.CHANNEL)));
    }

    /** A mock connection factory can't subscribe, so the listener container is created but never started. */
    private static BeanPostProcessor doNotStartListeners() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof RedisMessageListenerContainer container) {
                    container.setAutoStartup(false);
                }
                return bean;
            }
        };
    }

    /** A template the repositories can be built on; nothing here talks to MongoDB. */
    private static MongoTemplate mongoTemplateWithoutAServer() {
        MongoDatabaseFactory factory = mock(MongoDatabaseFactory.class);
        when(factory.getExceptionTranslator()).thenReturn(new MongoExceptionTranslator());
        return new MongoTemplate(factory);
    }

    private ApplicationContextRunner withRepositories() {
        return runner
                .withBean(UserRepository.class, () -> mock(UserRepository.class))
                .withBean(ApiKeyRepository.class, () -> mock(ApiKeyRepository.class))
                .withBean(RoleRepository.class, () -> mock(RoleRepository.class));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", " "})
    void blankMode_isOffAsTheConvertersReadIt(String mode) {
        withRepositories().withPropertyValues("openframe.access.mode=" + mode)
                .run(context -> assertThat(context).doesNotHaveBean(AccessResolver.class));
    }
}
