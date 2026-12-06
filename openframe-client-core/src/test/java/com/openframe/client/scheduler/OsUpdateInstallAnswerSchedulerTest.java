package com.openframe.client.scheduler;

import com.openframe.client.service.rmm.osupdate.OsUpdateOnDeviceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateInstallAnswerSchedulerTest {

    @Mock private OsUpdateOnDeviceService osUpdateOnDeviceService;

    @InjectMocks private OsUpdateInstallAnswerScheduler scheduler;

    @Test
    void run_tick_unansweredInstallsClosed() {
        // setup

        // execution
        scheduler.run();

        // verifications
        verify(osUpdateOnDeviceService).closeUnansweredInstalls();
    }

    @Test
    void run_closingThrows_swallowed() {
        // setup
        when(osUpdateOnDeviceService.closeUnansweredInstalls()).thenThrow(new IllegalStateException("mongo away"));

        // execution
        assertThatCode(() -> scheduler.run()).doesNotThrowAnyException();

        // verifications
        verify(osUpdateOnDeviceService).closeUnansweredInstalls();
    }
}
