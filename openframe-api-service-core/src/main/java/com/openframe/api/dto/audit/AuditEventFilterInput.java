package com.openframe.api.dto.audit;

import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditOutcome;
import lombok.Data;

import java.time.Instant;
import java.util.List;

@Data
public class AuditEventFilterInput {
    private Instant occurredFrom;
    private Instant occurredTo;
    private List<AuditActorType> actorTypes;
    private List<String> actorIds;
    private List<String> actions;
    private List<AuditOutcome> outcomes;
    private List<String> targetTypes;
    private List<String> targetIds;
    private List<String> organizationIds;
    private Boolean withoutOrganization;
    private List<String> deviceIds;
    private String correlationId;
    private String parentEventId;
    private String rootEventId;
    private List<String> remoteSessionIds;
    private Boolean topLevelOnly;
}
