package com.openframe.api.dto.audit;

import lombok.Getter;
import lombok.experimental.SuperBuilder;

import java.util.List;
import java.util.Map;

@Getter
@SuperBuilder
public class AuditEventDetails extends AuditEventSummary {
    private int schemaVersion;
    private List<String> actorRoles;
    private String sourceIp;
    private String userAgent;
    private String sessionId;
    private String tenantId;
    private Map<String, Object> details;
    private Map<String, Object> changes;
}
