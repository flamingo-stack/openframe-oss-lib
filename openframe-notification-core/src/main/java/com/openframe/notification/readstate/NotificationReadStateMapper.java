package com.openframe.notification.readstate;

import com.openframe.data.document.notification.Notification;
import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.notification.spec.NotificationEntityRef;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

/** Projects the inbox fields copied from a published notification. */
@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface NotificationReadStateMapper {

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "notificationId", source = "notification.id")
    @Mapping(target = "recipientType", source = "recipientType")
    @Mapping(target = "recipientId", source = "recipientId")
    @Mapping(target = "status", constant = "UNREAD")
    @Mapping(target = "type", source = "notification.type")
    @Mapping(target = "entityType", source = "entity.type")
    @Mapping(target = "entityId", source = "entity.id")
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "readAt", ignore = true)
    @Mapping(target = "tenantId", ignore = true)
    @Mapping(target = "organizationIds", ignore = true)
    NotificationReadState toUnreadRow(Notification notification, NotificationEntityRef entity,
                                      RecipientType recipientType, String recipientId);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "notificationId", source = "notificationId")
    @Mapping(target = "recipientType", source = "recipientType")
    @Mapping(target = "recipientId", source = "recipientId")
    @Mapping(target = "status", constant = "UNREAD")
    @Mapping(target = "category", source = "category")
    @Mapping(target = "entityType", source = "entity.type")
    @Mapping(target = "entityId", source = "entity.id")
    @Mapping(target = "title", source = "title")
    @Mapping(target = "type", ignore = true)
    @Mapping(target = "severity", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "readAt", ignore = true)
    @Mapping(target = "tenantId", ignore = true)
    @Mapping(target = "organizationIds", ignore = true)
    NotificationReadState toUnreadRow(String notificationId, NotificationCategory category, String title,
                                      NotificationEntityRef entity, RecipientType recipientType, String recipientId);
}
