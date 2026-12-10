package com.openframe.client.scheduler;

import com.openframe.client.service.mdm.FleetMdmEnrollmentSyncService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetMdmEnrollmentSyncSchedulerTest {

    @Mock
    private FleetMdmEnrollmentSyncService syncService;

    @InjectMocks
    private FleetMdmEnrollmentSyncScheduler scheduler;

    @Test
    void run_scheduledTick_runsTheSyncOnce() {
        // execution
        scheduler.run();

        // verifications
        verify(syncService).sync();
    }

    @Test
    void run_syncFails_failureLoggedNotThrown() {
        // setup
        when(syncService.sync()).thenThrow(new IllegalStateException("Fleet MDM is not configured"));

        // execution
        Throwable thrown = catchThrowable(scheduler::run);

        // verifications
        assertThat(thrown).isNull();
    }
}
