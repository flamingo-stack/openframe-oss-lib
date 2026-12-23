package com.openframe.data.pinot.model;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.List;

@Value
@Builder
public class AuditEventProjection {
    String id;
    String schemaVersion;
    Instant occurredAt;
    String action;
    String outcome;
    String reason;
    String actorType;
    String actorId;
    String actorName;
    String actorEmail;
    List<String> actorRoles;
    String onBehalfOfId;
    String onBehalfOfName;
    String approverId;
    String approverName;
    String originTool;
    String sourceIp;
    String userAgent;
    String sessionId;
    String remoteSessionId;
    String correlationId;
    String parentEventId;
    String rootEventId;
    String tenantId;
    String organizationId;
    String organizationName;
    String deviceId;
    String deviceName;
    String targetType;
    String targetId;
    String targetName;
    String details;
    String changes;
}
