package com.openframe.stream.service;

import com.openframe.data.config.CacheConfig;
import com.openframe.data.redis.OpenframeRedisKeyBuilder;
import com.openframe.data.redis.OpenframeRedisProperties;
import com.openframe.data.service.IntegratedToolService;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.sdk.fleetmdm.model.AssignedHost;
import com.openframe.sdk.fleetmdm.model.Policy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetMdmCacheServicePolicyCacheTest {

    private static final String POLICY_CACHE = "fleetPolicyCache";
    private static final String TENANT_ID = "tenant-a";
    private static final Long POLICY_ID = 5L;

    @Mock private IntegratedToolService integratedToolService;
    @Mock private FleetMdmClient fleetMdmClient;
    @Mock private RedisConnectionFactory redisConnectionFactory;

    private AnnotationConfigApplicationContext context;
    private FleetMdmCacheService service;
    private Policy policy;

    @BeforeEach
    void setUp() {
        AssignedHost assignedHost = new AssignedHost();
        assignedHost.setId(7L);
        policy = new Policy();
        policy.setId(POLICY_ID);
        policy.setName("Disk encryption");
        policy.setCritical(true);
        policy.setHostsIncludeAny(List.of(assignedHost));
        FleetMdmCacheService target = new FleetMdmCacheService(integratedToolService, null, null);
        ReflectionTestUtils.setField(target, "fleetMdmClient", fleetMdmClient);
        ReflectionTestUtils.setField(target, "clientByTenant", new ConcurrentHashMap<>(Map.of(TENANT_ID, fleetMdmClient)));
        context = new AnnotationConfigApplicationContext();
        TestPropertyValues.of("fleet.mdm.base-url=http://fleet-service:8080").applyTo(context);
        context.register(CachingConfig.class);
        context.registerBean(FleetMdmCacheService.class, () -> target);
        context.refresh();
        service = context.getBean(FleetMdmCacheService.class);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void reproducesBug_CU_17tkuw6gd93_cacheMissWithPresentPolicy_policyReturned() {
        // setup
        when(fleetMdmClient.getPolicyById(POLICY_ID)).thenReturn(policy);

        // execution
        Optional<Policy> result = service.getPolicyById(POLICY_ID, TENANT_ID);

        // verifications
        assertThat(result).containsSame(policy);
    }

    @Test
    void getPolicyById_secondLookup_servedFromCache() {
        // setup
        when(fleetMdmClient.getPolicyById(POLICY_ID)).thenReturn(policy);

        // execution
        service.getPolicyById(POLICY_ID, TENANT_ID);
        Optional<Policy> second = service.getPolicyById(POLICY_ID, TENANT_ID);

        // verifications
        assertThat(second).containsSame(policy);
        verify(fleetMdmClient).getPolicyById(POLICY_ID);
    }

    @Test
    void getPolicyById_withoutTenantSecondLookup_servedFromCache() {
        // setup
        when(fleetMdmClient.getPolicyById(POLICY_ID)).thenReturn(policy);

        // execution
        service.getPolicyById(POLICY_ID);
        Optional<Policy> second = service.getPolicyById(POLICY_ID);

        // verifications
        assertThat(second).containsSame(policy);
        verify(fleetMdmClient).getPolicyById(POLICY_ID);
    }

    @Test
    void getPolicyById_policyMissingThenCreated_absenceNotCached() {
        // setup
        when(fleetMdmClient.getPolicyById(POLICY_ID)).thenReturn(null, policy);

        // execution
        Optional<Policy> first = service.getPolicyById(POLICY_ID, TENANT_ID);
        Optional<Policy> second = service.getPolicyById(POLICY_ID, TENANT_ID);

        // verifications
        assertThat(first).isEmpty();
        assertThat(second).containsSame(policy);
    }

    @Test
    void getPolicyById_withoutTenantPolicyMissingThenCreated_absenceNotCached() {
        // setup
        when(fleetMdmClient.getPolicyById(POLICY_ID)).thenReturn(null, policy);

        // execution
        Optional<Policy> first = service.getPolicyById(POLICY_ID);
        Optional<Policy> second = service.getPolicyById(POLICY_ID);

        // verifications
        assertThat(first).isEmpty();
        assertThat(second).containsSame(policy);
    }

    @Test
    void getPolicyById_transportFailureThenRecovery_failureNotCached() {
        // setup
        FleetMdmException failure = new FleetMdmException("Failed to fetch Fleet policy 5", new RuntimeException("boom"));
        when(fleetMdmClient.getPolicyById(POLICY_ID)).thenThrow(failure).thenReturn(policy);

        // execution
        Optional<Policy> first = service.getPolicyById(POLICY_ID, TENANT_ID);
        Optional<Policy> second = service.getPolicyById(POLICY_ID, TENANT_ID);

        // verifications
        assertThat(first).isEmpty();
        assertThat(second).containsSame(policy);
    }

    @Test
    void evictPolicyCache_policyCached_nextLookupLoadsAgain() {
        // setup
        when(fleetMdmClient.getPolicyById(POLICY_ID)).thenReturn(policy);
        service.getPolicyById(POLICY_ID, TENANT_ID);

        // execution
        service.evictPolicyCache(POLICY_ID, TENANT_ID);
        service.getPolicyById(POLICY_ID, TENANT_ID);

        // verifications
        verify(fleetMdmClient, times(2)).getPolicyById(POLICY_ID);
    }

    @Test
    void fleetPolicyCache_productionRedisSerializer_policyRestored() {
        // setup
        SerializationPair<Object> serializer = policyCacheSerializer();

        // execution
        ByteBuffer stored = serializer.write(policy);
        Object restored = serializer.read(stored);

        // verifications
        assertThat(restored)
                .isInstanceOf(Policy.class)
                .usingRecursiveComparison()
                .isEqualTo(policy);
    }

    private SerializationPair<Object> policyCacheSerializer() {
        OpenframeRedisProperties properties = new OpenframeRedisProperties();
        properties.setTenantId("shared");
        OpenframeRedisKeyBuilder keyBuilder = new OpenframeRedisKeyBuilder(properties);
        RedisCacheManager cacheManager =
                (RedisCacheManager) new CacheConfig().cacheManager(redisConnectionFactory, keyBuilder);
        cacheManager.initializeCaches();
        return cacheManager.getCacheConfigurations().get(POLICY_CACHE).getValueSerializationPair();
    }

    @Configuration
    @EnableCaching
    static class CachingConfig {

        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager();
        }
    }
}
