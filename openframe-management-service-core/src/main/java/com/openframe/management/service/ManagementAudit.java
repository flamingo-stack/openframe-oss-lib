package com.openframe.management.service;

import com.openframe.audit.AuditRecorder;
import com.openframe.audit.targets.ToolCredentialParts;
import com.openframe.data.document.tool.IntegratedTool;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class ManagementAudit {

    private final AuditRecorder auditRecorder;

    public void recordToolCredentialViews(List<IntegratedTool> tools) {
        auditRecorder.recordAll(ToolCredentialParts.views(tools));
    }
}
