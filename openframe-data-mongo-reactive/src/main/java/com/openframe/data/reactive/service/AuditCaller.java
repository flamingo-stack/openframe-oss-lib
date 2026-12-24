package com.openframe.data.reactive.service;

import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditRequestInfo;
import lombok.With;

public record AuditCaller(@With AuditActor actor, AuditRequestInfo requestInfo, String servedTenantId) {
}
