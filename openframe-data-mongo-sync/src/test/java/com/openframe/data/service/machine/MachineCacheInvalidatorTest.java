package com.openframe.data.service.machine;

import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.redis.MachineIdCacheService;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.RedisConnectionFailureException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MachineCacheInvalidatorTest {

    private final CacheManager cacheManager = mock(CacheManager.class);
    private final ToolConnectionRepository connections = mock(ToolConnectionRepository.class);
    private final MachineCacheInvalidator invalidator = new MachineCacheInvalidator(cacheManager, connections);

    @Test
    void everyEntryOfTheMachine_isEvicted() {
        Cache byId = mock(Cache.class);
        Cache byAgent = mock(Cache.class);
        Cache byTenantAgent = mock(Cache.class);
        when(cacheManager.getCache(MachineIdCacheService.MACHINE_BY_ID_CACHE)).thenReturn(byId);
        when(cacheManager.getCache(MachineIdCacheService.MACHINE_CACHE)).thenReturn(byAgent);
        when(cacheManager.getCache(MachineIdCacheService.TENANT_MACHINE_CACHE)).thenReturn(byTenantAgent);
        ToolConnection connection = new ToolConnection();
        connection.setTenantId("t1");
        connection.setToolType(ToolType.FLEET_MDM);
        connection.setAgentToolId("a1");
        when(connections.findByMachineId("m1")).thenReturn(List.of(connection));

        invalidator.invalidate("m1");

        verify(byId).evict("m1");
        verify(byAgent).evict("a1");
        verify(byTenantAgent).evict("t1:" + ToolType.FLEET_MDM + ":a1");
    }

    @Test
    void aRedisFailure_doesNotFailTheStoredWrite() {
        when(cacheManager.getCache(any())).thenThrow(new RedisConnectionFailureException("redis down"));

        assertThatCode(() -> invalidator.invalidate("m1")).doesNotThrowAnyException();
    }

    @Test
    void theBean_existsOnlyWhileRedisIsOn() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(CacheManager.class, () -> cacheManager)
                .withBean(ToolConnectionRepository.class, () -> connections)
                .withUserConfiguration(MachineCacheInvalidator.class);

        runner.withPropertyValues("spring.redis.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(MachineCacheInvalidator.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(MachineCacheInvalidator.class));
    }
}
