package com.openframe.api.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "pinot.tables.audit-events.name")
public class AuditSignInsTable {

    @Value("${pinot.tables.audit-sign-ins.name:}")
    private final String name;
    @Value("${pinot.tables.audit-sign-ins.retention-days:365}")
    private final int retentionDays;

    public boolean isRead() {
        throw new UnsupportedOperationException("isRead");
    }

    public Duration getSearchablePeriod() {
        throw new UnsupportedOperationException("getSearchablePeriod");
    }
}
