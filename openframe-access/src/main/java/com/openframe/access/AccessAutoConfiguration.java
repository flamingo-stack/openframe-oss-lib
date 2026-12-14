package com.openframe.access;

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

/**
 * The access resolver and its cache invalidation, in every servlet service that has the user, key and role
 * repositories. Nothing calls it until the authentication converter is switched on.
 */
@AutoConfiguration
@ConditionalOnBean({UserRepository.class, ApiKeyRepository.class, RoleRepository.class})
public class AccessAutoConfiguration {

    @Bean
    AccessResolver accessResolver(UserRepository users, ApiKeyRepository apiKeys, RoleRepository roles) {
        return new AccessResolver(users, apiKeys, roles);
    }

    /** Always present; it tells the other pods only where Redis is switched on. */
    @Bean
    AccessCacheInvalidation accessCacheInvalidation(AccessResolver resolver,
                                                    ObjectProvider<AccessChangePublisher> publisher) {
        return new AccessCacheInvalidation(resolver, publisher.getIfAvailable(() -> AccessChangePublisher.LOCAL_ONLY));
    }

    /** Cache invalidation across pods, where Spring Data Redis is on the classpath and Redis is switched on. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    @ConditionalOnProperty(name = "spring.redis.enabled", havingValue = "true")
    static class RedisInvalidation {

        @Bean
        AccessChangePublisher redisAccessChangePublisher(StringRedisTemplate redis) {
            return new RedisAccessChangePublisher(redis);
        }

        /** Listens on the invalidation channel. */
        @Bean
        RedisMessageListenerContainer accessInvalidationListenerContainer(RedisConnectionFactory connectionFactory,
                                                                         AccessCacheInvalidation invalidation) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connectionFactory);
            container.addMessageListener(new RedisAccessChangeListener(invalidation),
                    new ChannelTopic(RedisAccessChangePublisher.CHANNEL));
            return container;
        }
    }
}
