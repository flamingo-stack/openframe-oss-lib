package com.openframe.client.scheduler;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.service.rmm.osupdate.OsUpdateOnDeviceService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateInstallSchedulerTest {

    @Mock private OsUpdateOnDeviceService osUpdateOnDeviceService;

    @Spy private OsUpdateInstallMetrics osUpdateInstallMetrics = new OsUpdateInstallMetrics(new SimpleMeterRegistry());

    @InjectMocks private OsUpdateInstallScheduler scheduler;

    @Test
    void run_tick_sentCommandsClosedThenUnansweredInstalls() {
        // setup
        InOrder steps = inOrder(osUpdateOnDeviceService);

        // execution
        scheduler.run();

        // verifications
        steps.verify(osUpdateOnDeviceService).closeSentInstallCommands();
        steps.verify(osUpdateOnDeviceService).closeUnansweredInstalls();
    }

    @Test
    void run_closingSentCommandsThrows_swallowedAndUnansweredInstallsStillClosed() {
        // setup
        when(osUpdateOnDeviceService.closeSentInstallCommands()).thenThrow(new IllegalStateException("mongo away"));

        // execution
        assertThatCode(() -> scheduler.run()).doesNotThrowAnyException();

        // verifications
        verify(osUpdateOnDeviceService).closeUnansweredInstalls();
    }

    @Test
    void run_closingUnansweredInstallsThrows_swallowedAfterTheSentCommandsWereClosed() {
        // setup
        when(osUpdateOnDeviceService.closeUnansweredInstalls()).thenThrow(new IllegalStateException("mongo away"));

        // execution
        assertThatCode(() -> scheduler.run()).doesNotThrowAnyException();

        // verifications
        verify(osUpdateOnDeviceService).closeSentInstallCommands();
    }
}
