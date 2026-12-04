package com.openframe.api.dto.audit;

import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class AuditEventFilters {
    List<AuditEventFilterOption> actorTypes;
    List<AuditEventFilterOption> actions;
    List<AuditEventFilterOption> outcomes;
    List<AuditEventFilterOption> targetTypes;
    List<AuditEventFilterOption> organizations;
    int withoutOrganizationCount;
    int filteredCount;
}
