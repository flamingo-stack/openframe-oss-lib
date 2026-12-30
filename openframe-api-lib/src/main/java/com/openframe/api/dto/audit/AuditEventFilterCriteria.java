package com.openframe.api.dto.audit;

import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditOutcome;
import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.List;

@Value
@Builder(toBuilder = true)
public class AuditEventFilterCriteria {
    Instant occurredFrom;
    Instant occurredTo;
    List<AuditActorType> actorTypes;
    List<String> actorIds;
    List<String> actions;
    List<AuditOutcome> outcomes;
    List<String> targetTypes;
    List<String> targetIds;
    List<String> organizationIds;
    boolean withoutOrganization;
    List<String> deviceIds;
    String correlationId;
    String parentEventId;
    String rootEventId;
    List<String> remoteSessionIds;
    boolean topLevelOnly;
    String search;
}
