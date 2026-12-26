package com.openframe.data.repository.rmm.software;

import com.mongodb.bulk.BulkWriteResult;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.BulkOperationException;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive;

/** A concurrent summary refresh invalidates the batch snapshot. The caller must recalculate on conflict. */
@RequiredArgsConstructor
final class SummaryBatch<K, T> {

    private static final String UPDATED_AT = "updatedAt";
    private static final int DUPLICATE_KEY = 11000;

    private final MongoTemplate mongoTemplate;
    private final Class<T> type;
    private final String keyField;
    private final String tenantId;

    boolean write(List<K> keys, Map<K, Instant> previous, Map<K, T> summaries) {
        List<K> absent = keys.stream().filter(key -> !previous.containsKey(key) && !summaries.containsKey(key)).toList();
        if (appearedDuringAggregation(absent)) {
            return false;
        }
        if (previous.isEmpty() && summaries.isEmpty()) {
            return true;
        }
        BulkOperations bulk = mongoTemplate.bulkOps(BulkOperations.BulkMode.ORDERED, type);
        summaries.keySet().stream().filter(previous::containsKey)
                .forEach(key -> replace(bulk, key, previous.get(key), summaries.get(key)));
        previous.keySet().stream().filter(key -> !summaries.containsKey(key))
                .forEach(key -> bulk.remove(unchanged(key, previous.get(key))));
        summaries.keySet().stream().filter(key -> !previous.containsKey(key))
                .forEach(key -> bulk.insert(MongoReplacements.withoutId(mongoTemplate, summaries.get(key))));
        return execute(bulk, previous.size());
    }

    private boolean appearedDuringAggregation(List<K> absent) {
        if (absent.isEmpty()) {
            return false;
        }
        Query query = Query.query(Criteria.where("tenantId").is(tenantId).and(keyField).in(absent));
        return mongoTemplate.exists(query, type);
    }

    private Query unchanged(K key, Instant stamp) {
        return Query.query(Criteria.where("tenantId").is(tenantId)
                .and(keyField).is(key).and(UPDATED_AT).is(stamp));
    }

    private void replace(BulkOperations bulk, K key, Instant stamp, T summary) {
        Document replacement = MongoReplacements.withoutId(mongoTemplate, summary);
        if (stamp != null && replacement.getDate(UPDATED_AT).getTime() <= stamp.toEpochMilli()) {
            replacement.put(UPDATED_AT, Date.from(stamp.plusMillis(1)));
        }
        bulk.replaceOne(unchanged(key, stamp), replacement);
    }

    private boolean execute(BulkOperations bulk, int expected) {
        try {
            BulkWriteResult result = bulk.execute();
            return result.getMatchedCount() + result.getDeletedCount() == expected;
        } catch (DuplicateKeyException conflict) {
            return retryOutsideTransaction(conflict);
        } catch (BulkOperationException failure) {
            return handleBulkFailure(failure);
        }
    }

    private static boolean handleBulkFailure(BulkOperationException failure) {
        boolean duplicateOnly = !failure.getErrors().isEmpty()
                && failure.getErrors().stream().allMatch(error -> error.getCode() == DUPLICATE_KEY);
        if (!duplicateOnly) {
            throw failure;
        }
        return retryOutsideTransaction(failure);
    }

    private static boolean retryOutsideTransaction(RuntimeException conflict) {
        if (isActualTransactionActive()) {
            throw conflict;
        }
        return false;
    }
}
