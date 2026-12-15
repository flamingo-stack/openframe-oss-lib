package com.openframe.management.scheduler;

import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.management.service.WindowsDiskEncryptionResyncService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WindowsDiskEncryptionResyncSchedulerTest {

    @Mock private IntegratedToolRepository toolRepository;
    @Mock private WindowsDiskEncryptionResyncService resyncService;
    @InjectMocks private WindowsDiskEncryptionResyncScheduler scheduler;

    @Test
    void resync_handsTheFleetToolToTheService() {
        // setup
        IntegratedTool tool = new IntegratedTool();
        when(toolRepository.findByKey("fleetmdm-server")).thenReturn(Optional.of(tool));

        // execution
        scheduler.resync();

        // verifications
        verify(resyncService).resyncIfNeeded(tool);
    }

    @Test
    void resync_withoutTheFleetTool_doesNothing() {
        // setup
        when(toolRepository.findByKey("fleetmdm-server")).thenReturn(Optional.empty());

        // execution
        scheduler.resync();

        // verifications
        verifyNoInteractions(resyncService);
    }

    @Test
    void resync_failure_staysInsideTheTick() {
        // setup
        IntegratedTool tool = new IntegratedTool();
        when(toolRepository.findByKey("fleetmdm-server")).thenReturn(Optional.of(tool));
        doThrow(new IllegalStateException("Fleet refused")).when(resyncService).resyncIfNeeded(tool);

        // execution / verifications
        assertThatCode(scheduler::resync).doesNotThrowAnyException();
        verify(resyncService).resyncIfNeeded(tool);
    }
}
