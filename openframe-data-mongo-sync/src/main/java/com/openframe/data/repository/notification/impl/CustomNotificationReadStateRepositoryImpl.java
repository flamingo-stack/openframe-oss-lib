package com.openframe.data.repository.notification.impl;

import com.mongodb.MongoBulkWriteException;
import com.mongodb.bulk.BulkWriteError;
import com.mongodb.bulk.BulkWriteResult;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.mongo.CustomerScopeBypass;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.TenantAwareRepositorySupport;
import com.openframe.data.repository.notification.CustomNotificationReadStateRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.mongodb.BulkOperationException;
import org.springframework.data.mongodb.core.BulkOperations;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static java.util.stream.Collectors.toUnmodifiableSet;

/** Stores inbox rows and identifies which recipients this write may notify. */
@ConditionalOnProperty(name = "openframe.tenant-isolation.enabled", havingValue = "true")
@CustomerScopeBypass("a person's own notification read state, which carries no customer")
public class CustomNotificationReadStateRepositoryImpl extends TenantAwareRepositorySupport implements CustomNotificationReadStateRepository {

    private static final int MONGO_DUPLICATE_KEY = 11000;

    public CustomNotificationReadStateRepositoryImpl(TenantAwareMongoTemplate mongoTemplate) {
        super(mongoTemplate);
    }

    @Override
    public void bulkInsertUnordered(List<NotificationReadState> rows) {
        insertNewRows(rows);
    }

    @Override
    public List<NotificationReadState> insertNewRows(List<NotificationReadState> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        try {
            return insertUnordered(rows).wasAcknowledged() ? rows : List.of();
        } catch (BulkOperationException ex) {
            return reconcileDuplicateKeys(rows, ex);
        }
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
        if (ex.getCause() instanceof MongoBulkWriteException cause && cause.getWriteConcernError() != null) {
            return false;
        }
        return !ex.getErrors().isEmpty() && ex.getErrors().stream().allMatch(error -> error.getCode() == MONGO_DUPLICATE_KEY);
    }
}
