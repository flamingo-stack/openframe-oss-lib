package com.openframe.api.dto.audit;

import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditOutcome;
import lombok.Getter;
import lombok.experimental.SuperBuilder;

import java.time.Instant;

@Getter
@SuperBuilder
public class AuditEventSummary {
    private String id;
    private String eventId;
    private Instant occurredAt;
    private String action;
    private String actionLabel;
    private AuditOutcome outcome;
    private String reason;
    private AuditActorType actorType;
    private String actorId;
    private String actorName;
    private String actorEmail;
    private String onBehalfOfId;
    private String onBehalfOfName;
    private String approverId;
    private String approverName;
    private String originTool;
    private String sourceIp;
    private String correlationId;
    private String parentEventId;
    private String rootEventId;
    private String organizationId;
    private String organizationName;
    private String deviceId;
    private String deviceName;
    private String targetType;
    private String targetTypeLabel;
    private String targetId;
    private String targetName;
    private String remoteSessionId;
}
