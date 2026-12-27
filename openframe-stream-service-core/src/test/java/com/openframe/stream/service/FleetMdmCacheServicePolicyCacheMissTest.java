package com.openframe.stream.service;

import com.openframe.data.service.IntegratedToolService;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetMdmCacheServicePolicyCacheMissTest {

    private static final String TENANT_ID = "tenant-a";
    private static final Long POLICY_ID = 5L;

    @Mock private IntegratedToolService integratedToolService;
    @Mock private FleetMdmClient fleetMdmClient;

    private AnnotationConfigApplicationContext context;
    private FleetMdmCacheService service;
    private Policy policy;

    @BeforeEach
    void setUp() {
        policy = new Policy();
        policy.setId(POLICY_ID);
        FleetMdmCacheService target = new FleetMdmCacheService(integratedToolService, null, null);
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

    @Configuration
    @EnableCaching
    static class CachingConfig {

        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager();
        }
    }
}
