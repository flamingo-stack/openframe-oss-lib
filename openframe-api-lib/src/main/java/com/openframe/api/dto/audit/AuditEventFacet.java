package com.openframe.api.dto.audit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuditEventFacet {
    ACTOR_TYPES("actorTypes"),
    ACTIONS("actions"),
    OUTCOMES("outcomes"),
    TARGET_TYPES("targetTypes"),
    ORGANIZATIONS("organizations"),
    WITHOUT_ORGANIZATION_COUNT("withoutOrganizationCount"),
    FILTERED_COUNT("filteredCount");

    private final String graphQlField;
}
