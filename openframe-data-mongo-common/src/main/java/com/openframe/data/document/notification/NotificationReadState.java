package com.openframe.data.document.notification;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;

@Document(collection = "notification_read_states")
@CompoundIndexes({
        @CompoundIndex(
                name = "recipient_notification_unique",
                def = "{'recipientId': 1, 'recipientType': 1, 'notificationId': 1}",
                unique = true),
        @CompoundIndex(
                name = "recipient_status",
                def = "{'recipientId': 1, 'recipientType': 1, 'status': 1}"),
        @CompoundIndex(
                name = "recipient_category_status",
                def = "{'recipientId': 1, 'recipientType': 1, 'category': 1, 'status': 1}"),
        @CompoundIndex(
                name = "recipient_type_status",
                def = "{'recipientId': 1, 'recipientType': 1, 'type': 1, 'status': 1}"),
        // Never edit a live index def in place — startup dies with IndexOptionsConflict.
        @CompoundIndex(
                name = "tenant_recipient_entity_status",
                def = "{'tenantId': 1, 'recipientId': 1, 'recipientType': 1, 'entityType': 1, 'status': 1, 'entityId': 1}"),
        // Entity-wide reads (archive) carry no recipient, so the index above stops at tenantId for them.
        @CompoundIndex(
                name = "tenant_entity_status",
                def = "{'tenantId': 1, 'entityType': 1, 'entityId': 1, 'status': 1}")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NotificationReadState implements TenantScoped {

    @Id
    private String id;

    private String recipientId;

    private RecipientType recipientType;

    private String notificationId;

    private ReadStatus status;

    private NotificationCategory category;

    private NotificationEntityType entityType;

    private String entityId;

    private String title;

    private String type;

    private NotificationSeverity severity;

    @CreatedDate
    @Indexed(expireAfterSeconds = NotificationRetention.HISTORY_TTL_SECONDS) // 30-day retention, mirrors Notification
    private Instant createdAt;

    private Instant readAt;

    /**
     * The customers the notification is about, as its audience named them when it was sent; empty or missing for a
     * notification about no customer, and on rows stored before the field existed. A person limited to some customers
     * no longer sees a row none of whose customers is still theirs.
     */
    private List<String> organizationIds;

    private String tenantId;

}
