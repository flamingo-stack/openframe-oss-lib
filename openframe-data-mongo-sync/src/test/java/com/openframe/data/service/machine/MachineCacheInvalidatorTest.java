package com.openframe.data.service.machine;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

import static com.openframe.data.repository.redis.MachineIdCacheService.INVALIDATION_CHANNEL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class MachineCacheInvalidatorTest {

    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final MachineCacheInvalidator invalidator = new MachineCacheInvalidator(redisTemplate);

    @Test
    void theMachineId_isSentToTheInvalidationChannel() {
        invalidator.invalidate("m1");

        verify(redisTemplate).convertAndSend(INVALIDATION_CHANNEL, "m1");
    }

    @Test
    void aRedisFailure_doesNotFailTheStoredWrite() {
        doThrow(new RedisConnectionFailureException("redis down")).when(redisTemplate).convertAndSend(any(), any());

        assertThatCode(() -> invalidator.invalidate("m1")).doesNotThrowAnyException();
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
