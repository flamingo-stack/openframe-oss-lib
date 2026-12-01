package com.openframe.audit;

@FunctionalInterface
public interface AuditScope extends AutoCloseable {

    @Override
    void close();
}
