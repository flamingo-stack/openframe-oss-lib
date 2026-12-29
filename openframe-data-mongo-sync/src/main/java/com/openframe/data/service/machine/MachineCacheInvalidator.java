package com.openframe.data.service.machine;

import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.repository.redis.MachineIdCacheService;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.openframe.data.repository.redis.MachineIdCacheService.MACHINE_BY_ID_CACHE;
import static com.openframe.data.repository.redis.MachineIdCacheService.MACHINE_CACHE;
import static com.openframe.data.repository.redis.MachineIdCacheService.TENANT_MACHINE_CACHE;

// Evicts the machine info the stream services cache, from the Redis they share with the writer.
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "spring.redis.enabled", havingValue = "true")
public class MachineCacheInvalidator {

    private final CacheManager cacheManager;
    private final ToolConnectionRepository toolConnectionRepository;

    // The write is already stored, so a Redis failure must not fail it; the cached info then expires by its TTL.
    public void invalidate(String machineId) {
        try {
            evict(MACHINE_BY_ID_CACHE, machineId);
            List<ToolConnection> connections = toolConnectionRepository.findByMachineId(machineId);
            connections.forEach(connection -> {
                evict(MACHINE_CACHE, connection.getAgentToolId());
                evict(TENANT_MACHINE_CACHE, MachineIdCacheService.tenantMachineKey(connection));
            });
            log.info("Evicted cached machine info: machineId={} toolConnections={}", machineId, connections.size());
        } catch (Exception e) {
            log.warn("Failed to evict cached machine info, it expires by TTL: machineId={}", machineId, e);
        }
    }

    private void evict(String cacheName, String key) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.evict(key);
        }
    }
}
