package com.openframe.access;

import com.openframe.data.config.MongoSyncConfig;
import com.openframe.data.config.TenantAwareSyncConfig;
import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.mongo.CustomerScopeProvider;
import com.openframe.security.access.AccessModeEnforceCondition;
import com.openframe.security.access.AccessModeOnCondition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.util.Locale;

/**
 * The resolver, its cache invalidation and the token access, only when {@code openframe.access.mode} is
 * {@code shadow} or {@code enforce} (blank is off, as {@code AccessMode} reads it), so a service with it off has
 * none of it (no cache, no Redis subscription); after the Mongo configs, so the repositories already exist. A
 * service without the sync repositories on its classpath (the reactive gateway) never parses this class.
 */
@AutoConfiguration(after = {MongoSyncConfig.class, TenantAwareSyncConfig.class})
@Conditional(AccessModeOnCondition.class)
@ConditionalOnClass(name = {AccessAutoConfiguration.USER_REPOSITORY, AccessAutoConfiguration.API_KEY_REPOSITORY,
        AccessAutoConfiguration.ROLE_REPOSITORY})
@ConditionalOnBean({UserRepository.class, ApiKeyRepository.class, RoleRepository.class})
public class AccessAutoConfiguration {

    /** By name, so the check itself loads nothing on a classpath without them. */
    static final String USER_REPOSITORY = "com.openframe.data.repository.user.UserRepository";
    static final String API_KEY_REPOSITORY = "com.openframe.data.repository.apikey.ApiKeyRepository";
    static final String ROLE_REPOSITORY = "com.openframe.data.repository.access.RoleRepository";

    @Bean
    AccessResolver accessResolver(UserRepository users, ApiKeyRepository apiKeys, RoleRepository roles) {
        return new AccessResolver(users, apiKeys, roles);
    }

    /** The servlet chain's access for a token; super-tenant staff are not in this tenant's store. */
    @Bean
    TokenAccess tokenAccessResolver(AccessResolver resolver,
                                            @Value("${openframe.security.jwt.super-tenant-id:}") String superTenantId) {
        return new TokenAccess(resolver, superTenantId);
    }

    /**
     * The caller's customers for the Mongo customer filter. Enforce only: shadow answers with today's access, which
     * is every customer. A thread with no caller that touches a customer-scoped collection fails unless it is a
     * declared system job; {@code openframe.access.customer-scope.missing-caller=log} only logs it.
     */
    @Bean
    @Conditional(AccessModeEnforceCondition.class)
    CustomerScopeProvider customerScopeProvider(
            @Value("${openframe.access.customer-scope.missing-caller:fail}") String missingCaller) {
        return new SecurityContextCustomerScope(
                SecurityContextCustomerScope.MissingCaller.valueOf(missingCaller.trim().toUpperCase(Locale.ROOT)));
    }

    /** Schedulers and {@code @RunsAsSystem} methods run as system jobs, which the backstop lets through. Enforce only. */
    @Bean
    @Conditional(AccessModeEnforceCondition.class)
    @ConditionalOnClass(name = "org.aspectj.lang.annotation.Aspect")
    SystemEntryPoints systemEntryPoints() {
        return new SystemEntryPoints();
    }

    /** Kafka and Debezium consumers run as system jobs. Enforce only, and only where spring-kafka is present. */
    @Configuration(proxyBeanMethods = false)
    @Conditional(AccessModeEnforceCondition.class)
    @ConditionalOnClass(name = {"org.aspectj.lang.annotation.Aspect",
            "org.springframework.kafka.annotation.KafkaListener"})
    static class KafkaSystemEntryPoints {

        @Bean
        SystemEntryPoints.Kafka kafkaSystemEntryPoints() {
            return new SystemEntryPoints.Kafka();
        }
    }

    /** Decision 7: a customer a limited person creates joins their scope. Enforce only, like the filter. */
    @Bean
    @Conditional(AccessModeEnforceCondition.class)
    CreatorJoinsCustomerScope creatorJoinsCustomerScope(UserRepository users, AccessCacheInvalidation invalidation) {
        return new CreatorJoinsCustomerScope(users, invalidation);
    }

    /** Local eviction always; other pods are told only when Redis is on. */
    @Bean
    AccessCacheInvalidation accessCacheInvalidation(AccessResolver resolver,
                                                    ObjectProvider<AccessChangePublisher> publisher) {
        return new AccessCacheInvalidation(resolver, publisher.getIfAvailable(() -> AccessChangePublisher.LOCAL_ONLY));
    }

    /**
     * Eviction across pods over Redis. Carries the mode condition itself: a service that component-scans
     * {@code com.openframe} registers this nested class on its own, outside the outer class's conditions, and with
     * the mode off the invalidation it needs does not exist.
     */
    @Configuration(proxyBeanMethods = false)
    @Conditional(AccessModeOnCondition.class)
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
