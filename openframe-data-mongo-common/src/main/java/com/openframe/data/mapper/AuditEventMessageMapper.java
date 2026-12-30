package com.openframe.data.mapper;

import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.model.audit.AuditEventMessage;
import com.openframe.data.service.AuditDocumentConverter;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;
import org.springframework.beans.factory.annotation.Autowired;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public abstract class AuditEventMessageMapper {

    @Autowired
    protected AuditDocumentConverter documentConverter;

    @Mapping(target = "occurredAt", expression = "java(event.getOccurredAt().toEpochMilli())")
    @Mapping(target = "details", expression = "java(documentConverter.jsonTextOf(event.getDetails()))")
    @Mapping(target = "changes", expression = "java(documentConverter.jsonTextOf(event.getChanges()))")
    public abstract AuditEventMessage toMessage(AuditEvent event);
}
