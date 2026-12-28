package com.openframe.data.pinot.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuditEventCountColumn {
    ID("id"),
    ACTOR_TYPE("actorType"),
    ACTOR_NAME("actorName"),
    ACTION("action"),
    OUTCOME("outcome"),
    TARGET_TYPE("targetType"),
    TARGET_ID("targetId"),
    DEVICE_ID("deviceId"),
    ORGANIZATION_ID("organizationId"),
    PARENT_EVENT_ID("parentEventId"),
    ROOT_EVENT_ID("rootEventId");

    private final String columnName;
}
