package com.openframe.stream.audit;

import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StreamAuditTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final AuditActor DEVICE = AuditActor.fromAgent(MACHINE_ID, List.of(), TENANT_ID);
    private static final AuditContext LINKED_TO_THE_START =
            new AuditContext(DEVICE, null, "event-parent", "event-root");

    @Mock private FleetAuditEvents fleetAuditEvents;
    @Mock private MeshAuditEvents meshAuditEvents;
    @Mock private AuditRecorder auditRecorder;

    @Captor private ArgumentCaptor<AuditEntry> entryCaptor;

    @InjectMocks private StreamAudit streamAudit;

    @Test
    void recordRunEnd_script_storedByTheDeviceUnderTheEventThatStartedIt() {
        // setup
        deviceIsTheActor();
        ScriptExecution run = ScriptExecution.builder()
                .id("run-1").tenantId(TENANT_ID).machineId(MACHINE_ID).scriptId("script-1")
                .status(ExecutionStatus.SUCCESS)
                .parentEventId("event-parent").rootEventId("event-root")
                .build();

        // execution
        streamAudit.recordRunEnd(run);

        // verifications
        verify(auditRecorder).record(entryCaptor.capture(), eq(LINKED_TO_THE_START));
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getTargetId)
                .containsExactly(AuditAction.EXECUTION_END, AuditOutcome.SUCCESS, "run-1");
    }

    @Test
    void recordRunEnd_command_storedByTheDeviceUnderTheEventThatStartedIt() {
        // setup
        deviceIsTheActor();
        CommandExecution run = CommandExecution.builder()
                .id("run-2").tenantId(TENANT_ID).machineId(MACHINE_ID)
                .status(ExecutionStatus.SCRIPT_ERROR).exitCode(1)
                .parentEventId("event-parent").rootEventId("event-root")
                .build();

        // execution
        streamAudit.recordRunEnd(run);

        // verifications
        verify(auditRecorder).record(entryCaptor.capture(), eq(LINKED_TO_THE_START));
        assertThat(entryCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getTargetId)
                .containsExactly(AuditAction.EXECUTION_END, AuditOutcome.FAILURE, "run-2");
    }

    private void deviceIsTheActor() {
        when(auditRecorder.context(DEVICE)).thenReturn(new AuditContext(DEVICE, null, null));
    }
}
