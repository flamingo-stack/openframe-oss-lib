package com.openframe.api.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class AuditSignInsTableTest {

    private static final String AUDIT_TABLE = "pinot.tables.audit-events.name=dev_audit_events";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(AuditSignInsTable.class);

    @ParameterizedTest
    @CsvSource({"dev_audit_sign_ins, true", "'', false", "' ', false"})
    void isRead_nameSetOrNot_onlyWithAName(String name, boolean expected) {
        // setup
        AuditSignInsTable table = new AuditSignInsTable(name, 365);

        // execution
        boolean read = table.isRead();

        // verifications
        assertThat(read).isEqualTo(expected);
    }

    @Test
    void getSearchablePeriod_retentionOfTheTable_thatManyDays() {
        // setup
        AuditSignInsTable table = new AuditSignInsTable("dev_audit_sign_ins", 180);

        // execution
        Duration period = table.getSearchablePeriod();

        // verifications
        assertThat(period).isEqualTo(Duration.ofDays(180));
    }

    @Test
    void context_onlyTheAuditTableConfigured_notReadAndAYearByDefault() {
        // setup
        ApplicationContextRunner auditOnly = contextRunner.withPropertyValues(AUDIT_TABLE);

        // execution
        auditOnly.run(context -> {
            // verifications
            AuditSignInsTable table = context.getBean(AuditSignInsTable.class);
            assertThat(table.isRead()).isFalse();
            assertThat(table.getSearchablePeriod()).isEqualTo(Duration.ofDays(365));
        });
    }

    @Test
    void context_signInsTableConfigured_readWithItsRetention() {
        // setup
        ApplicationContextRunner both = contextRunner.withPropertyValues(AUDIT_TABLE,
                "pinot.tables.audit-sign-ins.name=dev_audit_sign_ins",
                "pinot.tables.audit-sign-ins.retention-days=400");

        // execution
        both.run(context -> {
            // verifications
            AuditSignInsTable table = context.getBean(AuditSignInsTable.class);
            assertThat(table.isRead()).isTrue();
            assertThat(table.getSearchablePeriod()).isEqualTo(Duration.ofDays(400));
        });
    }
}
