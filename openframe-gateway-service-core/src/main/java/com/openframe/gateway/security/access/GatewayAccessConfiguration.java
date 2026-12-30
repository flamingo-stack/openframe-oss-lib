package com.openframe.gateway.security.access;

import com.openframe.access.AccessCacheInvalidation;
import com.openframe.access.AccessChangePublisher;
import com.openframe.access.RedisAccessChangeListener;
import com.openframe.access.RedisAccessChangePublisher;
import com.openframe.data.reactive.repository.access.ReactiveRoleRepository;
import com.openframe.data.reactive.repository.user.ReactiveUserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * The gateway's access resolution, only when {@code openframe.access.mode} is {@code shadow} or {@code enforce}, or
 * one tenant's entry in {@code openframe.access.tenant-modes} is ({@link GatewayAccessModeOnCondition}): with every
 * mode off the gateway loads none of it (no cache, no Redis subscription). The gateway never changes access,
 * so it only listens for evictions.
 */
@Configuration(proxyBeanMethods = false)
@Conditional(GatewayAccessModeOnCondition.class)
public class GatewayAccessConfiguration {

    /** By name, as the servlet twin guards its listener: the check itself loads nothing without Redis. */
    static final String REDIS_LISTENER_CONTAINER = "org.springframework.data.redis.listener.RedisMessageListenerContainer";

    @Bean
    ReactiveAccessResolver reactiveAccessResolver(ReactiveUserRepository users, ReactiveRoleRepository roles) {
        return new ReactiveAccessResolver(users, roles);
    }

    /** Super-tenant staff are not in this tenant's store; the same property the servlet services read. */
    @Bean
    ReactiveTokenAccess reactiveTokenAccess(ReactiveAccessResolver resolver,
                                            @Value("${openframe.security.jwt.super-tenant-id:}") String superTenantId) {
        return new ReactiveTokenAccess(resolver, superTenantId);
    }

    @Bean
    AccessCacheInvalidation gatewayAccessCacheInvalidation(ReactiveAccessResolver resolver) {
        return new AccessCacheInvalidation(resolver, AccessChangePublisher.LOCAL_ONLY);
    }

    /**
     * Evictions from the services that change access, over Redis; the property the gateway's Redis config reads.
     * Carries the mode condition itself: the gateway applications find this class by component scan, which registers
     * a static nested configuration on its own, outside the outer class's condition.
     */
    @Configuration(proxyBeanMethods = false)
    @Conditional(GatewayAccessModeOnCondition.class)
    @ConditionalOnClass(name = GatewayAccessConfiguration.REDIS_LISTENER_CONTAINER)
    @ConditionalOnProperty(name = "spring.redis.enabled", havingValue = "true")
    static class RedisEvictions {

        @Bean
        RedisMessageListenerContainer gatewayAccessInvalidationListenerContainer(
                RedisConnectionFactory connectionFactory, AccessCacheInvalidation gatewayAccessCacheInvalidation) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connectionFactory);
            container.addMessageListener(new RedisAccessChangeListener(gatewayAccessCacheInvalidation),
                    new ChannelTopic(RedisAccessChangePublisher.CHANNEL));
            return container;
        }
    }
}
