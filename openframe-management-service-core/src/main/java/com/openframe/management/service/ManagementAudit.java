package com.openframe.management.service;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.targets.ToolCredentialParts;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.model.audit.AuditActor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static com.openframe.data.document.audit.AuditAction.PLATFORM_AGENT_LOG_KEY_CREATE;
import static com.openframe.data.document.audit.AuditAction.PLATFORM_TENANT_TOOL_REGISTER;
import static com.openframe.data.document.audit.AuditSystemActor.AGENT_LOG_KEY_SETUP;
import static com.openframe.data.document.audit.AuditSystemActor.TENANT_TOOL_SETUP;

@Component
@RequiredArgsConstructor
public class ManagementAudit {

    private final AuditRecorder auditRecorder;
    private final AuditedMethodRunner auditedMethodRunner;

    public void createAgentLogKey(BooleanSupplier work) {
        AuditContext setupContext = auditRecorder.context(AuditActor.system(AGENT_LOG_KEY_SETUP));
        auditRecorder.runInContext(setupContext, () -> auditedMethodRunner.runWhenChanged(PLATFORM_AGENT_LOG_KEY_CREATE,
                PLATFORM_AGENT_LOG_KEY_CREATE.getTargetType(), null, Map.of(), work));
    }

    public IntegratedTool registerTool(IntegratedTool tool, Supplier<IntegratedTool> work) {
        AuditCall auditCall = AuditCall.of(PLATFORM_TENANT_TOOL_REGISTER, tool.getId())
                .withTargetIdOf(saved -> ((IntegratedTool) saved).getId());
        AuditContext setupContext = auditRecorder.context(AuditActor.system(TENANT_TOOL_SETUP));
        return auditRecorder.runInContext(setupContext, () -> auditRecorder.runAsSystemJob(tool.getKey(),
                () -> auditedMethodRunner.run(auditCall, work::get)));
    }

    public void recordToolCredentialViews(List<IntegratedTool> tools) {
        auditRecorder.recordAll(ToolCredentialParts.views(tools));
    }
}
