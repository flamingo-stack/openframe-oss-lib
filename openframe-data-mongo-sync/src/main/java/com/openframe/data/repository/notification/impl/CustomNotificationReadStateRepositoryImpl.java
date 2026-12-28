package com.openframe.data.repository.notification.impl;

import com.mongodb.MongoBulkWriteException;
import com.mongodb.bulk.BulkWriteError;
import com.mongodb.bulk.BulkWriteResult;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.ReadStatus;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.data.mongo.CustomerScopeBypass;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.TenantAwareRepositorySupport;
import com.openframe.data.repository.notification.CategoryCount;
import com.openframe.data.repository.notification.CustomNotificationReadStateRepository;
import com.openframe.data.repository.notification.NotificationCustomerCriteria;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.mongodb.BulkOperationException;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static java.util.stream.Collectors.toUnmodifiableSet;
import static org.springframework.util.CollectionUtils.isEmpty;

/** Stores inbox rows and identifies which recipients this write may notify. */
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
        insertNewRows(rows);
    }

    @Override
    public List<NotificationReadState> insertNewRows(List<NotificationReadState> rows) {
        if (isEmpty(rows)) {
            return List.of();
        }
        try {
            return insertUnordered(rows).wasAcknowledged() ? rows : List.of();
        } catch (BulkOperationException ex) {
            return reconcileDuplicateKeys(rows, ex);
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

    private BulkWriteResult insertUnordered(List<NotificationReadState> rows) {
        return mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, NotificationReadState.class)
                .insert(rows)
                .execute();
    }

    private List<NotificationReadState> reconcileDuplicateKeys(List<NotificationReadState> rows, BulkOperationException ex) {
        if (!onlyDuplicateKeyErrors(ex)) {
            throw ex;
        }
        Set<Integer> duplicateIndexes = ex.getErrors().stream().map(BulkWriteError::getIndex)
                .collect(toUnmodifiableSet());
        int accountedFor = ex.getResult().getInsertedCount() + duplicateIndexes.size();
        if (accountedFor != rows.size()) {
            throw ex;
        }
        return IntStream.range(0, rows.size())
                .filter(index -> !duplicateIndexes.contains(index))
                .mapToObj(rows::get)
                .toList();
    }

    private static boolean onlyDuplicateKeyErrors(BulkOperationException ex) {
        boolean hasWriteConcernError = ex.getCause() instanceof MongoBulkWriteException cause
                && cause.getWriteConcernError() != null;
        if (hasWriteConcernError) {
            return false;
        }
        return !ex.getErrors().isEmpty() && ex.getErrors().stream().allMatch(error -> error.getCode() == MONGO_DUPLICATE_KEY);
    }
}
