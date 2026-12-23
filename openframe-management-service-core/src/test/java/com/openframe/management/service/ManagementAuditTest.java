package com.openframe.management.service;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.AuditedWork;
import com.openframe.data.document.audit.AuditSystemActor;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.model.audit.AuditActor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.Answer;

import java.util.Map;
import java.util.function.BooleanSupplier;

import static com.openframe.data.document.audit.AuditAction.PLATFORM_AGENT_LOG_KEY_CREATE;
import static com.openframe.data.document.audit.AuditAction.PLATFORM_TENANT_TOOL_REGISTER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ManagementAuditTest {

    private static final Answer<?> RUNS_THE_WORK = call -> call.<AuditedWork<?, ?>>getArgument(1).run();

    @Mock private AuditRecorder auditRecorder;
    @Mock private AuditedMethodRunner auditedMethodRunner;

    @Captor private ArgumentCaptor<AuditCall> callCaptor;

    @InjectMocks private ManagementAudit managementAudit;

    @Test
    void registerTool_firstRegistration_storedByTheToolSetupUnderTheIdOfTheSavedTool() {
        // setup
        runsAs(AuditSystemActor.TENANT_TOOL_SETUP);
        when(auditRecorder.runAsSystemJob(eq("fleetmdm-server"), any(AuditedWork.class)))
                .thenAnswer(RUNS_THE_WORK);
        when(auditedMethodRunner.run(any(AuditCall.class), any()))
                .thenAnswer(RUNS_THE_WORK);
        IntegratedTool newTool = IntegratedTool.builder().key("fleetmdm-server").build();
        IntegratedTool savedTool = IntegratedTool.builder().id("tool-1").key("fleetmdm-server").build();

        // execution
        IntegratedTool returned = managementAudit.registerTool(newTool, () -> savedTool);

        // verifications
        assertThat(returned).isSameAs(savedTool);
        verify(auditedMethodRunner).run(callCaptor.capture(), any());
        AuditCall auditCall = callCaptor.getValue();
        assertThat(auditCall.action()).isEqualTo(PLATFORM_TENANT_TOOL_REGISTER);
        assertThat(auditCall.targetIdBeforeCall().get()).isNull();
        assertThat(auditCall.targetIdOf().apply(savedTool)).isEqualTo("tool-1");
    }

    @Test
    void createAgentLogKey_keyCreated_storedByTheLogKeySetup() {
        // setup
        runsAs(AuditSystemActor.AGENT_LOG_KEY_SETUP);
        BooleanSupplier createIfMissing = () -> true;

        // execution
        managementAudit.createAgentLogKey(createIfMissing);

        // verifications
        verify(auditedMethodRunner).runWhenChanged(PLATFORM_AGENT_LOG_KEY_CREATE,
                PLATFORM_AGENT_LOG_KEY_CREATE.getTargetType(), null, Map.of(), createIfMissing);
    }

    private void runsAs(AuditSystemActor systemActor) {
        AuditActor actor = AuditActor.system(systemActor);
        AuditContext setupContext = new AuditContext(actor, null, null);
        when(auditRecorder.context(actor)).thenReturn(setupContext);
        when(auditRecorder.runInContext(eq(setupContext), any(AuditedWork.class)))
                .thenAnswer(RUNS_THE_WORK);
    }
}
