package com.openframe.data.model.audit;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditOriginTool;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditTargetType;
import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AuditEventMessage {

    String id;
    int schemaVersion;
    long occurredAt;
    String action;
    AuditOutcome outcome;
    String reason;
    AuditActorType actorType;
    String actorId;
    String actorName;
    String actorEmail;
    List<String> actorRoles;
    String onBehalfOfId;
    String onBehalfOfName;
    String approverId;
    String approverName;
    AuditOriginTool originTool;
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
    AuditTargetType targetType;
    String targetId;
    String targetName;
    String details;
    String changes;
}
