package com.openframe.data.repository.notification.impl;

import com.openframe.core.exception.InvalidCursorException;
import com.openframe.data.document.notification.Notification;
import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationEntityType;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.NotificationSeverity;
import com.openframe.data.document.notification.ReadStatus;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.TenantAwareRepositorySupport;
import com.openframe.data.repository.notification.CustomNotificationRepository;
import com.openframe.data.repository.notification.NotificationPage;
import com.openframe.data.repository.notification.NotificationCustomerCriteria;
import com.openframe.data.repository.notification.NotificationReadStateFilter;
import com.openframe.data.repository.notification.NotificationWithStatus;
import lombok.extern.slf4j.Slf4j;
import org.bson.types.ObjectId;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.springframework.util.CollectionUtils.isEmpty;

@Slf4j
@ConditionalOnProperty(name = "openframe.tenant-isolation.enabled", havingValue = "true")
public class CustomNotificationRepositoryImpl extends TenantAwareRepositorySupport implements CustomNotificationRepository {

    private static final String FIELD_ID = "_id";
    private static final String FIELD_TITLE = "title";
    private static final String FIELD_RECIPIENT_ID = "recipientId";
    private static final String FIELD_RECIPIENT_TYPE = "recipientType";
    private static final String FIELD_NOTIFICATION_ID = "notificationId";
    private static final String FIELD_STATUS = "status";
    private static final String FIELD_CATEGORY = "category";
    private static final String FIELD_TYPE = "type";
    private static final String FIELD_SEVERITY = "severity";
    private static final String FIELD_ENTITY_TYPE = "entityType";
    private static final String FIELD_ENTITY_ID = "entityId";

    private static final int MAX_BATCHES = 20;
    private static final int MAX_REFILL_BATCH_SIZE = 500;

    public CustomNotificationRepositoryImpl(TenantAwareMongoTemplate mongoTemplate) {
        super(mongoTemplate);
    }

    @Override
    public NotificationPage findPageForRecipient(String recipientId, RecipientType recipientType,
                                                 NotificationReadStateFilter filter,
                                                 String cursor, boolean backward,
                                                 Sort.Direction direction, int limit) {
        Sort.Direction effective = effectiveDirection(direction, backward);
        requireValidCursor(cursor);
        List<NotificationWithStatus> items = new ArrayList<>();
        String position = cursor;
        int batchSize = limit;
        for (int batch = 0; batch < MAX_BATCHES && items.size() < limit; batch++) {
            List<NotificationReadState> rows = fetchReadStates(
                    recipientId, recipientType, filter, position, effective, batchSize);
            items.addAll(fetchNotificationsPreservingOrder(rows));
            if (rows.size() < batchSize) {
                return pageOf(items, limit);
            }
            position = rows.getLast().getNotificationId();
            batchSize = Math.min(batchSize * 2, Math.max(limit, MAX_REFILL_BATCH_SIZE));
        }
        if (items.size() < limit) {
            log.warn("Notification page cut short by read states without a notification, recipientId: {}", recipientId);
        }
        return pageOf(items, limit);
    }

    private static NotificationPage pageOf(List<NotificationWithStatus> items, int limit) {
        return NotificationPage.of(items.stream().limit(limit).toList());
    }

    @Override
    public long countForRecipient(String recipientId, RecipientType recipientType, NotificationReadStateFilter filter) {
        Criteria criteria = recipientCriteria(recipientId, recipientType, filter);
        Query query = new Query(criteria);
        return mongoTemplate.count(query, NotificationReadState.class);
    }

    private Criteria recipientCriteria(String recipientId, RecipientType recipientType,
                                       NotificationReadStateFilter filter) {
        Criteria criteria = tenantCriteria()
                .and(FIELD_RECIPIENT_ID).is(recipientId)
                .and(FIELD_RECIPIENT_TYPE).is(recipientType);
        applyStatusFilter(criteria, filter.getRead());
        applyCategories(criteria, filter.getCategories());
        applyTypes(criteria, filter.getTypes());
        applySeverities(criteria, filter.getSeverities());
        applySearch(criteria, filter.getSearch());
        applyEntity(criteria, filter.getEntityType(), filter.getEntityId());
        if (filter.getCustomers() != null) {
            NotificationCustomerCriteria.narrow(criteria, filter.getCustomers());
        }
        return criteria;
    }

    private List<NotificationReadState> fetchReadStates(String recipientId, RecipientType recipientType,
                                                        NotificationReadStateFilter filter, String afterId,
                                                        Sort.Direction effectiveDirection, int limit) {
        Criteria criteria = recipientCriteria(recipientId, recipientType, filter);
        applyPosition(criteria, afterId, effectiveDirection);

        Query query = new Query(criteria);
        query.fields().include(FIELD_NOTIFICATION_ID).include(FIELD_STATUS);
        query.with(Sort.by(effectiveDirection, FIELD_NOTIFICATION_ID));
        query.limit(limit);

        return mongoTemplate.find(query, NotificationReadState.class);
    }

    private static Sort.Direction effectiveDirection(Sort.Direction requested, boolean backward) {
        Sort.Direction safe = requested != null ? requested : Sort.Direction.DESC;
        if (!backward) {
            return safe;
        }
        return safe == Sort.Direction.DESC ? Sort.Direction.ASC : Sort.Direction.DESC;
    }

    private List<NotificationWithStatus> fetchNotificationsPreservingOrder(List<NotificationReadState> rows) {
        List<ObjectId> objectIds = rows.stream()
                .map(NotificationReadState::getNotificationId)
                .filter(ObjectId::isValid)
                .map(ObjectId::new)
                .toList();
        if (objectIds.isEmpty()) {
            return List.of();
        }
        Map<String, Notification> byId = new HashMap<>();
        mongoTemplate.find(new Query(Criteria.where(FIELD_ID).in(objectIds)), Notification.class)
                .forEach(notification -> byId.put(notification.getId(), notification));
        return rows.stream()
                .filter(row -> byId.containsKey(row.getNotificationId()))
                .map(row -> new NotificationWithStatus(byId.get(row.getNotificationId()), row.getStatus()))
                .toList();
    }

    private static void applyStatusFilter(Criteria criteria, Boolean readFilter) {
        if (readFilter == null) {
            criteria.and(FIELD_STATUS).ne(ReadStatus.DELETED);
        } else if (readFilter) {
            criteria.and(FIELD_STATUS).in(ReadStatus.READ, ReadStatus.ARCHIVED);
        } else {
            criteria.and(FIELD_STATUS).is(ReadStatus.UNREAD);
        }
    }

    private static void applyCategories(Criteria criteria, List<NotificationCategory> categories) {
        if (isEmpty(categories)) {
            return;
        }
        criteria.and(FIELD_CATEGORY).in(categories);
    }

    private static void applyTypes(Criteria criteria, List<String> types) {
        if (isEmpty(types)) {
            return;
        }
        criteria.and(FIELD_TYPE).in(types);
    }

    private static void applySeverities(Criteria criteria, List<NotificationSeverity> severities) {
        if (isEmpty(severities)) {
            return;
        }
        criteria.and(FIELD_SEVERITY).in(severities);
    }

    // Both halves or nothing: a type without an id would list every row of that type, which no caller wants.
    private static void applyEntity(Criteria criteria, NotificationEntityType entityType, String entityId) {
        if (entityType == null || isBlank(entityId)) {
            return;
        }
        criteria.and(FIELD_ENTITY_TYPE).is(entityType).and(FIELD_ENTITY_ID).is(entityId);
    }

    private static void requireValidCursor(String cursor) {
        if (!isBlank(cursor) && !ObjectId.isValid(cursor)) {
            throw new InvalidCursorException();
        }
    }

    private static void applyPosition(Criteria criteria, String afterId, Sort.Direction effectiveDirection) {
        if (isBlank(afterId)) {
            return;
        }
        if (effectiveDirection == Sort.Direction.DESC) {
            criteria.and(FIELD_NOTIFICATION_ID).lt(afterId);
        } else {
            criteria.and(FIELD_NOTIFICATION_ID).gt(afterId);
        }
    }

    private static void applySearch(Criteria criteria, String search) {
        if (isBlank(search)) {
            return;
        }
        criteria.and(FIELD_TITLE).regex(Pattern.quote(search), "i");
    }
}
