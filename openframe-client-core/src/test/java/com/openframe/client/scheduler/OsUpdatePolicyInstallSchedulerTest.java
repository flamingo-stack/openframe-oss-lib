package com.openframe.client.scheduler;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.service.rmm.osupdate.OsUpdatePolicyInstallService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdatePolicyInstallSchedulerTest {

    @Mock private OsUpdatePolicyInstallService osUpdatePolicyInstallService;

    @Spy private OsUpdateInstallMetrics osUpdateInstallMetrics = new OsUpdateInstallMetrics(new SimpleMeterRegistry());

    @InjectMocks private OsUpdatePolicyInstallScheduler scheduler;

    @Test
    void run_tick_dueInstallsSent() {
        // execution
        scheduler.run();

        // verifications
        verify(osUpdatePolicyInstallService).sendDueInstalls(any(Instant.class));
    }

    @Test
    void run_sendingThrows_swallowedSoTheNextTickRuns() {
        // setup
        when(osUpdatePolicyInstallService.sendDueInstalls(any(Instant.class)))
                .thenThrow(new IllegalStateException("mongo away"));

        // execution + verifications
        assertThatCode(() -> scheduler.run()).doesNotThrowAnyException();
    }
}
