package com.openframe.data.pinot.model;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.List;

@Value
@Builder(toBuilder = true)
public class AuditEventQueryFilter {
    String tenantId;
    Instant occurredFrom;
    Instant occurredTo;
    List<String> actorTypes;
    List<String> actorIds;
    List<String> actions;
    List<String> outcomes;
    List<String> targetTypes;
    List<String> targetIds;
    String excludedTargetId;
    List<String> organizationIds;
    boolean withoutOrganization;
    List<String> deviceIds;
    String correlationId;
    List<String> parentEventIds;
    List<String> rootEventIds;
    List<String> remoteSessionIds;
    boolean topLevelOnly;
    AuditEventSearch search;
    boolean withDetails;
    boolean withChanges;
}
