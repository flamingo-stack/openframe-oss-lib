package com.openframe.data.service.machine;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static com.openframe.data.repository.redis.MachineIdCacheService.INVALIDATION_CHANNEL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class MachineCacheInvalidatorTest {

    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final MachineCacheInvalidator invalidator = new MachineCacheInvalidator(redisTemplate);

    @AfterEach
    void endTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void withoutATransaction_theMachineIdIsSentAtOnce() {
        invalidator.invalidateAfterCommit("m1");

        verify(redisTemplate).convertAndSend(INVALIDATION_CHANNEL, "m1");
    }

    @Test
    void inATransaction_theMachineIdIsSentOnlyAfterTheCommit() {
        TransactionSynchronizationManager.initSynchronization();

        invalidator.invalidateAfterCommit("m1");

        verifyNoInteractions(redisTemplate);
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        synchronizations.forEach(TransactionSynchronization::afterCommit);
        verify(redisTemplate).convertAndSend(INVALIDATION_CHANNEL, "m1");
    }

    @Test
    void aRedisFailure_doesNotFailTheStoredWrite() {
        doThrow(new RedisConnectionFailureException("redis down")).when(redisTemplate).convertAndSend(any(), any());

        assertThatCode(() -> invalidator.invalidateAfterCommit("m1")).doesNotThrowAnyException();
    }

    @Test
    void theBean_existsOnlyWhileRedisIsOn() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(StringRedisTemplate.class, () -> redisTemplate)
                .withUserConfiguration(MachineCacheInvalidator.class);

        runner.withPropertyValues("spring.redis.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(MachineCacheInvalidator.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(MachineCacheInvalidator.class));
    }
}
