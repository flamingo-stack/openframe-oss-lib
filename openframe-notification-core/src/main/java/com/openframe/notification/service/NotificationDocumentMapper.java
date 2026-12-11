package com.openframe.notification.service;

import com.openframe.data.document.notification.Notification;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

/** Builds the inbox document from a resolved notification command. */
@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface NotificationDocumentMapper {

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "tenantId", ignore = true)
    @Mapping(target = "type", expression = "java(command.getType().name())")
    @Mapping(target = "attributes", expression = "java(command.getAttributes())")
    Notification toDocument(NotificationCommand command);
}
