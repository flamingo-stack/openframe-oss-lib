package com.openframe.stream.audit;

import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.ExecutionAuditEntries;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.model.audit.AuditActor;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "openframe.audit.enabled", havingValue = "true")
public class StreamAudit {

    private final AuditRecorder auditRecorder;

    public void recordRunEnd(ScriptExecution run) {
        AuditContext runContext = deviceContextOf(run.getMachineId(), run.getTenantId())
                .withParent(run.getParentEventId(), run.getRootEventId());
        auditRecorder.record(ExecutionAuditEntries.endOf(run), runContext);
    }

    private AuditContext deviceContextOf(String machineId, String tenantId) {
        return auditRecorder.context(AuditActor.fromAgent(machineId, List.of(), tenantId));
    }

    public void recordRunEnd(CommandExecution run) {
        AuditContext runContext = deviceContextOf(run.getMachineId(), run.getTenantId())
                .withParent(run.getParentEventId(), run.getRootEventId());
        auditRecorder.record(ExecutionAuditEntries.endOf(run), runContext);
    }
}
