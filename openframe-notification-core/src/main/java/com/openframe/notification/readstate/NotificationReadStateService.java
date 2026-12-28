package com.openframe.notification.readstate;

import com.openframe.data.document.notification.Notification;
import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationEntityType;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.ReadStatus;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.data.repository.notification.CategoryCount;
import com.openframe.data.repository.notification.EntityCount;
import com.openframe.data.repository.notification.NotificationReadStateRepository;
import com.openframe.notification.spec.NotificationEntityRef;
import com.openframe.data.service.TenantIdProvider;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toUnmodifiableSet;

/** Creates and updates each recipient's inbox state. */
@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class NotificationReadStateService {

    // ARCHIVED is not yet read: any mark-read turns it into READ.
    private static final List<ReadStatus> UNREAD_OR_ARCHIVED = List.of(ReadStatus.UNREAD, ReadStatus.ARCHIVED);

    private final NotificationReadStateRepository repository;
    private final TenantIdProvider tenantIdProvider;
    private final List<NotificationReadEventListener> readEventListeners;
    private final NotificationReadStateMapper mapper;

    public void createForAudience(@NotBlank String notificationId,
                                  @NotNull NotificationCategory category,
                                  String title,
                                  @NotNull RecipientType recipientType,
                                  @NotEmpty Collection<String> recipientIds) {
        createForAudience(notificationId, category, title, null, recipientType, recipientIds);
    }

    public void createForAudience(@NotBlank String notificationId,
                                  @NotNull NotificationCategory category,
                                  String title,
                                  NotificationEntityRef entity,
                                  @NotNull RecipientType recipientType,
                                  @NotEmpty Collection<String> recipientIds) {
        repository.bulkInsertUnordered(recipientIds.stream()
                .map(recipientId -> mapper.toUnreadRow(notificationId, category, title, entity, recipientType, recipientId))
                .toList());
    }

    public void createForAudience(@NotNull Notification notification,
                                  NotificationEntityRef entity,
                                  @NotNull RecipientType recipientType,
                                  @NotEmpty Collection<String> recipientIds) {
        createForAudience(notification, entity, recipientType, recipientIds, Set.of());
    }

    /** Stores new unread rows of a notification about {@code customers} (empty: about no customer). */
    public void createForAudience(@NotNull Notification notification,
                                  NotificationEntityRef entity,
                                  @NotNull RecipientType recipientType,
                                  @NotEmpty Collection<String> recipientIds,
                                  @NotNull Collection<String> customers) {
        repository.bulkInsertUnordered(unreadRows(notification, entity, recipientType, recipientIds, customers));
    }

    /** Claims live delivery for the recipients whose unread rows this call inserted. */
    public Set<String> insertNewUnreadRecipients(@NotNull Notification notification,
                                                 NotificationEntityRef entity,
                                                 @NotNull RecipientType recipientType,
                                                 @NotEmpty Collection<String> recipientIds,
                                                 @NotNull Collection<String> customers) {
        List<NotificationReadState> inserted = repository.insertNewRows(
                unreadRows(notification, entity, recipientType, recipientIds, customers));
        return inserted.stream().map(NotificationReadState::getRecipientId).collect(toUnmodifiableSet());
    }

    /** Stores new unread rows without suppressing write errors in the caller's transaction. */
    public void createForAudienceInTransaction(@NotNull Notification notification,
                                               NotificationEntityRef entity,
                                               @NotNull RecipientType recipientType,
                                               @NotEmpty Collection<String> recipientIds) {
        createForAudienceInTransaction(notification, entity, recipientType, recipientIds, Set.of());
    }

    /** As {@link #createForAudience(Notification, NotificationEntityRef, RecipientType, Collection, Collection)}, in the caller's transaction. */
    public void createForAudienceInTransaction(@NotNull Notification notification,
                                               NotificationEntityRef entity,
                                               @NotNull RecipientType recipientType,
                                               @NotEmpty Collection<String> recipientIds,
                                               @NotNull Collection<String> customers) {
        repository.insert(unreadRows(notification, entity, recipientType, recipientIds, customers));
    }

    private List<NotificationReadState> unreadRows(Notification notification, NotificationEntityRef entity,
                                                    RecipientType recipientType, Collection<String> recipientIds,
                                                    Collection<String> customers) {
        List<String> organizationIds = customers.isEmpty() ? null : customers.stream().sorted().toList();
        return recipientIds.stream()
                .map(recipientId -> unreadRow(notification, entity, recipientType, recipientId, organizationIds))
                .toList();
    }

    private NotificationReadState unreadRow(Notification notification, NotificationEntityRef entity,
                                            RecipientType recipientType, String recipientId,
                                            List<String> organizationIds) {
        NotificationReadState row = mapper.toUnreadRow(notification, entity, recipientType, recipientId);
        row.setOrganizationIds(organizationIds);
        return row;
    }

    public boolean hasUnread(@NotBlank String recipientId, @NotNull RecipientType recipientType) {
        return repository.existsByRecipientIdAndRecipientTypeAndStatus(
                recipientId, recipientType, ReadStatus.UNREAD);
    }

    /**
     * As {@link #hasUnread(String, RecipientType)}, for a person limited to {@code customers}: a notification about
     * customers none of which is still theirs does not count.
     */
    public boolean hasUnread(@NotBlank String recipientId, @NotNull RecipientType recipientType,
                             @NotNull Set<String> customers) {
        return repository.existsUnreadForCustomers(recipientId, recipientType, customers);
    }

    public List<NotificationReadState> findRecipients(@NotBlank String notificationId) {
        return repository.findByNotificationId(notificationId);
    }

    public boolean markRead(@NotBlank String recipientId,
                            @NotNull RecipientType recipientType,
                            @NotBlank String notificationId) {
        boolean transitioned = repository.markAsRead(recipientId, recipientType, notificationId, UNREAD_OR_ARCHIVED) > 0;
        if (transitioned) {
            publish(recipientId, recipientType, List.of(notificationId), NotificationReadEvent.Transition.READ);
        }
        return transitioned;
    }

    public long markAllAsRead(@NotBlank String recipientId, @NotNull RecipientType recipientType) {
        List<String> notYetReadIds = notificationIds(
                repository.findByRecipientIdAndRecipientTypeAndStatusIn(recipientId, recipientType, UNREAD_OR_ARCHIVED));
        if (notYetReadIds.isEmpty()) {
            return 0L;
        }
        // Flip the snapshot, not "everything unread": one arriving in between would turn read with
        // nobody retracting its push. What turns read here is exactly what gets published.
        String tenantId = tenantIdProvider.getTenantId();
        long flipped = repository.markAsReadByIds(tenantId, recipientId, recipientType, notYetReadIds, UNREAD_OR_ARCHIVED);
        publish(recipientId, recipientType, notYetReadIds, NotificationReadEvent.Transition.READ);
        return flipped;
    }

    /**
     * Moves a notification out of the active list into history for EVERY recipient at once by
     * flipping their UNREAD rows to READ. Intended for lifecycle-resolve events (e.g. an approval
     * request resolved by one admin) so the notification stops being actionable for all recipients
     * while remaining visible in history. Rows already READ or DELETED are left untouched.
     *
     * @return number of recipient rows moved from UNREAD to READ
     */
    public long dismissForAllRecipients(@NotBlank String notificationId) {
        List<NotificationReadState> unreadRows = repository.findByNotificationId(notificationId).stream()
                .filter(row -> row.getStatus() == ReadStatus.UNREAD)
                .toList();
        long flipped = repository.markAllRecipientsRead(notificationId);
        for (NotificationReadState row : unreadRows) {
            publish(row.getRecipientId(), row.getRecipientType(),
                    List.of(notificationId), NotificationReadEvent.Transition.READ);
        }
        return flipped;
    }

    public long archiveEntityForAllRecipients(@NotNull NotificationEntityType entityType, @NotBlank String entityId) {
        String tenantId = tenantIdProvider.getTenantId();
        List<NotificationReadState> unreadRows = repository.findUnreadByEntity(entityType, entityId, tenantId);
        long archived = repository.archiveUnreadByEntity(entityType, entityId, tenantId);
        for (NotificationReadState row : unreadRows) {
            publish(row.getRecipientId(), row.getRecipientType(),
                    List.of(row.getNotificationId()), NotificationReadEvent.Transition.ARCHIVED);
        }
        return archived;
    }

    public long markEntitiesAsReadForAllRecipients(@NotNull NotificationEntityType entityType,
                                                   @NotNull Collection<String> entityIds) {
        String tenantId = tenantIdProvider.getTenantId();
        List<NotificationReadState> unreadRows = repository.findUnreadByEntities(entityType, entityIds, tenantId);
        if (unreadRows.isEmpty()) {
            return 0L;
        }
        List<String> rowIds = unreadRows.stream().map(NotificationReadState::getId).toList();
        long flipped = repository.markRowsAsRead(tenantId, rowIds);
        Map<Recipient, List<String>> notificationIdsByRecipient = unreadRows.stream()
                .collect(groupingBy(row -> new Recipient(row.getRecipientId(), row.getRecipientType()),
                        mapping(NotificationReadState::getNotificationId, toList())));
        notificationIdsByRecipient.forEach((recipient, notificationIds) ->
                publish(recipient.id(), recipient.type(), notificationIds, NotificationReadEvent.Transition.READ));
        return flipped;
    }

    public boolean deleteNotification(@NotBlank String recipientId,
                                      @NotNull RecipientType recipientType,
                                      @NotBlank String notificationId) {
        boolean transitioned = repository.softDelete(recipientId, recipientType, notificationId) > 0;
        if (transitioned) {
            publish(recipientId, recipientType, List.of(notificationId), NotificationReadEvent.Transition.DELETED);
        }
        return transitioned;
    }

    public long deleteAllRead(@NotBlank String recipientId, @NotNull RecipientType recipientType) {
        List<String> readIds = notificationIds(
                repository.findByRecipientIdAndRecipientTypeAndStatus(recipientId, recipientType, ReadStatus.READ));
        if (readIds.isEmpty()) {
            return 0L;
        }
        String tenantId = tenantIdProvider.getTenantId();
        long deleted = repository.softDeleteByIds(tenantId, recipientId, recipientType, readIds);
        publish(recipientId, recipientType, readIds, NotificationReadEvent.Transition.DELETED);
        return deleted;
    }

    public Map<NotificationCategory, Long> unreadCountsByCategory(@NotBlank String recipientId,
                                                                  @NotNull RecipientType recipientType) {
        List<CategoryCount> rows = repository.unreadCountsByCategory(recipientId, recipientType, tenantIdProvider.getTenantId());
        return countsByCategory(rows);
    }

    /**
     * As {@link #unreadCountsByCategory(String, RecipientType)}, for a person limited to {@code customers}: a
     * notification about customers none of which is still theirs is not counted.
     */
    public Map<NotificationCategory, Long> unreadCountsByCategory(@NotBlank String recipientId,
                                                                  @NotNull RecipientType recipientType,
                                                                  @NotNull Set<String> customers) {
        List<CategoryCount> rows = repository.unreadCountsByCategoryForCustomers(recipientId, recipientType, customers);
        return countsByCategory(rows);
    }

    private static Map<NotificationCategory, Long> countsByCategory(List<CategoryCount> rows) {
        Map<NotificationCategory, Long> counts = new EnumMap<>(NotificationCategory.class);
        for (CategoryCount row : rows) {
            if (row.category() != null) {
                counts.put(row.category(), row.count());
            }
        }
        return counts;
    }

    public Map<String, Long> unreadCountsByEntity(@NotBlank String recipientId,
                                                  @NotNull RecipientType recipientType,
                                                  @NotNull NotificationEntityType entityType) {
        String tenantId = tenantIdProvider.getTenantId();
        List<EntityCount> rows = repository.unreadCountsByEntity(recipientId, recipientType, entityType, tenantId);
        return countsById(rows);
    }

    public Map<String, Long> unreadCountsByEntity(@NotBlank String recipientId,
                                                  @NotNull RecipientType recipientType,
                                                  @NotNull NotificationEntityType entityType,
                                                  @NotNull Collection<String> entityIds) {
        if (entityIds.isEmpty()) {
            return Map.of();
        }
        String tenantId = tenantIdProvider.getTenantId();
        List<EntityCount> rows = repository.unreadCountsByEntityIds(
                recipientId, recipientType, entityType, entityIds, tenantId);
        return countsById(rows);
    }

    private Map<String, Long> countsById(List<EntityCount> rows) {
        Map<String, Long> counts = new HashMap<>(rows.size());
        for (EntityCount row : rows) {
            String entityId = row.entityId();
            if (entityId != null) {
                counts.put(entityId, row.count());
            }
        }
        return counts;
    }

    public long markEntityAsRead(@NotBlank String recipientId,
                                 @NotNull RecipientType recipientType,
                                 @NotNull NotificationEntityType entityType,
                                 @NotBlank String entityId) {
        return markEntitiesAsRead(recipientId, recipientType, entityType, List.of(entityId));
    }

    public long markEntitiesAsRead(@NotBlank String recipientId,
                                   @NotNull RecipientType recipientType,
                                   @NotNull NotificationEntityType entityType,
                                   @NotNull Collection<String> entityIds) {
        String tenantId = tenantIdProvider.getTenantId();
        List<NotificationReadState> notYetReadRows = repository.findByRecipientIdAndRecipientTypeAndEntities(
                recipientId, recipientType, entityType, entityIds, UNREAD_OR_ARCHIVED, tenantId);
        List<String> notYetReadIds = notificationIds(notYetReadRows);
        if (notYetReadIds.isEmpty()) {
            return 0L;
        }
        // Flip the snapshot, not the entities: whatever turns read here is exactly what gets published,
        // so no notification can end up read with its push banner still on someone's phone.
        long flipped = repository.markAsReadByIds(tenantId, recipientId, recipientType, notYetReadIds, UNREAD_OR_ARCHIVED);
        publish(recipientId, recipientType, notYetReadIds, NotificationReadEvent.Transition.READ);
        return flipped;
    }

    private void publish(String recipientId, RecipientType recipientType,
                         List<String> notificationIds, NotificationReadEvent.Transition transition) {
        if (notificationIds.isEmpty()) {
            return;
        }
        NotificationReadEvent event =
                new NotificationReadEvent(recipientId, recipientType, List.copyOf(notificationIds), transition);
        for (NotificationReadEventListener listener : readEventListeners) {
            try {
                listener.onReadStateChanged(event);
            } catch (Exception ex) {
                log.warn("Read-event listener {} failed for recipient {} ({} notification(s)): {}",
                        listener.getClass().getSimpleName(), recipientId, notificationIds.size(), ex.getMessage());
            }
        }
    }

    private static List<String> notificationIds(List<NotificationReadState> rows) {
        return rows.stream().map(NotificationReadState::getNotificationId).toList();
    }

    private record Recipient(String id, RecipientType type) {
    }
}
