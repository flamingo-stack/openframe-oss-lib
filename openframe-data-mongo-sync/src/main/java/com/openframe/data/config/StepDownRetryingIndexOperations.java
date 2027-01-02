package com.openframe.data.config;

import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.IndexOptions;

import java.util.List;

/**
 * Index operations whose idempotent calls (create, list) wait out a primary step-down. Drops and
 * alters go straight through: retrying them is the caller's call.
 */
class StepDownRetryingIndexOperations implements IndexOperations {

    private final IndexOperations delegate;
    private final String collection;
    private final StepDownRetry retry;

    StepDownRetryingIndexOperations(IndexOperations delegate, String collection, StepDownRetry retry) {
        this.delegate = delegate;
        this.collection = collection;
        this.retry = retry;
    }

    @Override
    public String createIndex(IndexDefinition indexDefinition) {
        return retry.call("Index on " + collection, () -> delegate.createIndex(indexDefinition));
    }

    @Override
    public List<IndexInfo> getIndexInfo() {
        return retry.call("Index list of " + collection, delegate::getIndexInfo);
    }

    @Override
    public void alterIndex(String name, IndexOptions options) {
        delegate.alterIndex(name, options);
    }

    @Override
    public void dropIndex(String name) {
        delegate.dropIndex(name);
    }

    @Override
    public void dropAllIndexes() {
        delegate.dropAllIndexes();
    }
}
