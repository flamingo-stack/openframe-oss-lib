package com.openframe.access;

import com.openframe.data.config.MongoSyncConfig;
import com.openframe.data.config.TenantAwareSyncConfig;
import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/** The resolver and its cache invalidation; after the Mongo configs, so the repositories already exist. */
@AutoConfiguration(after = {MongoSyncConfig.class, TenantAwareSyncConfig.class})
@ConditionalOnBean({UserRepository.class, ApiKeyRepository.class, RoleRepository.class})
public class AccessAutoConfiguration {

    @Bean
    AccessResolver accessResolver(UserRepository users, ApiKeyRepository apiKeys, RoleRepository roles) {
        return new AccessResolver(users, apiKeys, roles);
    }

    /** Local eviction always; other pods are told only when Redis is on. */
    @Bean
    AccessCacheInvalidation accessCacheInvalidation(AccessResolver resolver,
                                                    ObjectProvider<AccessChangePublisher> publisher) {
        return new AccessCacheInvalidation(resolver, publisher.getIfAvailable(() -> AccessChangePublisher.LOCAL_ONLY));
    }

    /** Eviction across pods over Redis. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    @ConditionalOnProperty(name = "spring.redis.enabled", havingValue = "true")
    static class RedisInvalidation {

        @Bean
        AccessChangePublisher redisAccessChangePublisher(StringRedisTemplate redis) {
            return new RedisAccessChangePublisher(redis);
        }

        @Bean
        RedisMessageListenerContainer accessInvalidationListenerContainer(RedisConnectionFactory connectionFactory,
                                                                         AccessCacheInvalidation invalidation) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connectionFactory);
            return listenOnChannel(container, invalidation);
        }

        /** Subscribes this pod's invalidation to the channel. */
        static RedisMessageListenerContainer listenOnChannel(RedisMessageListenerContainer container,
                                                             AccessCacheInvalidation invalidation) {
            container.addMessageListener(new RedisAccessChangeListener(invalidation),
                    new ChannelTopic(RedisAccessChangePublisher.CHANNEL));
            return container;
        }
    }
}
