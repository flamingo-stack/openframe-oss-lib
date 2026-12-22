package com.openframe.stream.audit;

import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.ExecutionAuditEntries;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.enums.IntegratedToolType;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "openframe.audit.enabled", havingValue = "true")
public class StreamAudit {

    private final FleetAuditEvents fleetAuditEvents;
    private final MeshAuditEvents meshAuditEvents;
    private final AuditRecorder auditRecorder;

    public void recordToolEvents(DeserializedDebeziumMessage message, IntegratedToolEnrichedData enriched) {
        IntegratedToolType tool = message.getIntegratedToolType();
        if (!StringUtils.hasText(enriched.getTenantId())) {
            log.warn("{} event {} of type {} has no tenant, no audit event recorded", tool, message.getToolEventId(),
                    message.getSourceEventType());
            return;
        }
        try {
            List<ToolAuditEvent> events = tool == IntegratedToolType.FLEET
                    ? fleetAuditEvents.eventsOf(message, enriched)
                    : meshAuditEvents.eventsOf(message, enriched);
            events.forEach(this::record);
        } catch (RuntimeException e) {
            log.error("Audit events of {} event {} of type {} not recorded", tool, message.getToolEventId(),
                    message.getSourceEventType(), e);
        }
    }

    private void record(ToolAuditEvent event) {
        AuditContext context = auditRecorder.context(event.actor());
        AuditContext contextOfEvent = event.parentEventId() == null
                ? context
                : context.withParent(event.parentEventId(), event.rootEventId());
        auditRecorder.record(event.entry(), contextOfEvent);
    }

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
