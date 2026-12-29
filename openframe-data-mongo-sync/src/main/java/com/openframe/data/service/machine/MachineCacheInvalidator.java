package com.openframe.data.service.machine;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.openframe.data.repository.redis.MachineIdCacheService.INVALIDATION_CHANNEL;

// Tells the stream services to drop a machine's cached info; each evicts its own entries, whose keys name its own tenant.
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnClass(StringRedisTemplate.class)
@ConditionalOnProperty(name = "spring.redis.enabled", havingValue = "true")
public class MachineCacheInvalidator {

    private final StringRedisTemplate redisTemplate;

    // Sent before the commit, a stream service could cache the old machine again right after it evicted it.
    public void invalidateAfterCommit(String machineId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            invalidate(machineId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                invalidate(machineId);
            }
        });
    }

    // The write is already stored, so a Redis failure must not fail it; the cached info then expires by its TTL.
    private void invalidate(String machineId) {
        try {
            redisTemplate.convertAndSend(INVALIDATION_CHANNEL, machineId);
            log.info("Published machine cache invalidation: machineId={}", machineId);
        } catch (Exception e) {
            log.warn("Failed to publish machine cache invalidation, cached info expires by TTL: machineId={}",
                    machineId, e);
        }
    }
}
