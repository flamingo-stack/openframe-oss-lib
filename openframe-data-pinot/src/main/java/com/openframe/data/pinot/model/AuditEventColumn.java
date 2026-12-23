package com.openframe.data.pinot.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuditEventColumn {
    ACTOR_TYPE("actorType"),
    ACTOR_NAME("actorName"),
    ACTION("action"),
    OUTCOME("outcome"),
    TARGET_TYPE("targetType"),
    ORGANIZATION_ID("organizationId");

    private final String columnName;
}
