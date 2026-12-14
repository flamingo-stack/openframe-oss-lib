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

    /** Cache invalidation across pods, where Spring Data Redis is on the classpath. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    static class RedisInvalidation {

        @Bean
        AccessCacheInvalidation accessCacheInvalidation(AccessResolver resolver,
                                                        ObjectProvider<StringRedisTemplate> redis) {
            return new AccessCacheInvalidation(resolver, redis.getIfAvailable());
        }

        /** Listens on the invalidation channel where Redis is switched on. */
        @Bean
        @ConditionalOnProperty(name = "spring.redis.enabled", havingValue = "true")
        RedisMessageListenerContainer accessInvalidationListenerContainer(RedisConnectionFactory connectionFactory,
                                                                         AccessCacheInvalidation invalidation) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connectionFactory);
            container.addMessageListener(invalidation, new ChannelTopic(AccessCacheInvalidation.CHANNEL));
            return container;
        }
    }
}
