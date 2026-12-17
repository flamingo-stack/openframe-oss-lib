package com.openframe.data.mapper;

import com.github.f4b6a3.ulid.UlidCreator;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import lombok.Builder;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.ReportingPolicy;

import java.time.Instant;
import java.util.Objects;

/** Maps audit entries and the context of their execution to persisted events. */
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface AuditEventMapper {

    int MAX_TEXT_LENGTH = 1024;

    default AuditEvent toEvent(AuditEntry entry, AuditActor actor, AuditRequestInfo requestInfo, String tenantId,
                               String parentEventId, String rootEventId, Instant occurredAt) {
        AuditEventMappingContext context = AuditEventMappingContext.builder()
                .requestInfo(requestInfo)
                .tenantId(tenantId)
                .parentEventId(parentEventId)
                .rootEventId(rootEventId)
                .occurredAt(occurredAt)
                .build();
        return toEvent(entry, actor, context);
    }

    @Mapping(target = "id", expression = "java(idOf(entry))")
    @Mapping(target = "parentEventId", source = "context.parentEventId")
    @Mapping(target = "rootEventId", source = "context.rootEventId")
    @Mapping(target = "schemaVersion", expression = "java(AuditEvent.SCHEMA_VERSION)")
    @Mapping(target = "action", source = "entry.action.name")
    @Mapping(target = "occurredAt", source = "context.occurredAt")
    @Mapping(target = "targetType", expression = "java(entry.targetTypeOrDefault())")
    @Mapping(target = "details", expression = "java(entry.plainDetails())")
    @Mapping(target = "tenantId", source = "context.tenantId")
    @Mapping(target = "actorType", source = "actor.type")
    @Mapping(target = "actorId", source = "actor.id")
    @Mapping(target = "actorEmail", source = "actor.email")
    @Mapping(target = "actorRoles", source = "actor.roles")
    @Mapping(target = "sourceIp", source = "context.requestInfo.ip")
    @Mapping(target = "userAgent", source = "context.requestInfo.userAgent", qualifiedByName = "cut")
    @Mapping(target = "reason", source = "entry.reason", qualifiedByName = "cut")
    @Mapping(target = "correlationId", source = "context.requestInfo.requestId")
    @Mapping(target = "sessionId", source = "context.requestInfo.sessionId")
    @Mapping(target = "approverId", source = "actor.approver.id")
    AuditEvent toEvent(AuditEntry entry, AuditActor actor, AuditEventMappingContext context);

    /** Carries request metadata and resolved display names for the event. */
    @Builder
    record AuditEventMappingContext(AuditRequestInfo requestInfo, String tenantId, String parentEventId,
                                    String rootEventId, Instant occurredAt, String actorName, String onBehalfOfName,
                                    String approverName, String organizationName, String deviceName) {
    }

    default String idOf(AuditEntry entry) {
        return Objects.requireNonNullElseGet(entry.getId(), () -> UlidCreator.getUlid().toString());
    }

    @Named("cut")
    default String cut(String text) {
        boolean fits = text == null || text.codePointCount(0, text.length()) <= MAX_TEXT_LENGTH;
        return fits ? text : text.substring(0, text.offsetByCodePoints(0, MAX_TEXT_LENGTH));
    }
}
