package com.openframe.data.repository.notification.impl;

import com.openframe.data.mongo.CustomerScopeBypass;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.TenantAwareRepositorySupport;
import com.openframe.data.document.notification.ReadStatus;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.data.repository.notification.CategoryCount;
import com.openframe.data.repository.notification.CustomNotificationReadStateRepository;
import com.openframe.data.repository.notification.NotificationCustomerCriteria;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.mongodb.BulkOperationException;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;
import java.util.Set;

@Slf4j
@ConditionalOnProperty(name = "openframe.tenant-isolation.enabled", havingValue = "true")
@CustomerScopeBypass("a person's own notification read state; its customers are filtered by the reads that need it")
public class CustomNotificationReadStateRepositoryImpl extends TenantAwareRepositorySupport implements CustomNotificationReadStateRepository {

    private static final int MONGO_DUPLICATE_KEY = 11000;
    private static final String FIELD_RECIPIENT_ID = "recipientId";
    private static final String FIELD_RECIPIENT_TYPE = "recipientType";
    private static final String FIELD_STATUS = "status";
    private static final String FIELD_CATEGORY = "category";
    private static final String COUNT = "count";

    public CustomNotificationReadStateRepositoryImpl(TenantAwareMongoTemplate mongoTemplate) {
        super(mongoTemplate);
    }

    @Override
    public void bulkInsertUnordered(List<NotificationReadState> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        try {
            mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, NotificationReadState.class)
                    .insert(rows)
                    .execute();
        } catch (BulkOperationException ex) {
            if (!allDuplicateKeyErrors(ex)) {
                throw ex;
            }
            log.debug("bulkInsertUnordered swallowed {} duplicate-key errors", ex.getErrors().size());
        }
    }

    @Override
    public boolean existsUnreadForCustomers(String recipientId, RecipientType recipientType, Set<String> customers) {
        Query query = new Query(unreadForCustomers(recipientId, recipientType, customers));
        return mongoTemplate.exists(query, NotificationReadState.class);
    }

    @Override
    public List<CategoryCount> unreadCountsByCategoryForCustomers(String recipientId, RecipientType recipientType,
                                                                 Set<String> customers) {
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(unreadForCustomers(recipientId, recipientType, customers)),
                Aggregation.group(FIELD_CATEGORY).count().as(COUNT));
        return mongoTemplate.aggregate(aggregation, NotificationReadState.class, CategoryCount.class)
                .getMappedResults();
    }

    private Criteria unreadForCustomers(String recipientId, RecipientType recipientType, Set<String> customers) {
        Criteria unread = tenantCriteria()
                .and(FIELD_RECIPIENT_ID).is(recipientId)
                .and(FIELD_RECIPIENT_TYPE).is(recipientType)
                .and(FIELD_STATUS).is(ReadStatus.UNREAD);
        return NotificationCustomerCriteria.narrow(unread, customers);
    }

    private static boolean allDuplicateKeyErrors(BulkOperationException ex) {
        if (ex.getErrors().isEmpty()) {
            return false;
        }
        return ex.getErrors().stream().allMatch(err -> err.getCode() == MONGO_DUPLICATE_KEY);
    }
}
