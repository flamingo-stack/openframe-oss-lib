package com.openframe.management.config.pinot;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OssPinotTables {

    @Bean
    public PinotConfig devicesPinotTable() {
        return PinotConfig.builder()
                .name("devices")
                .schemaFile("schema-devices.json")
                .tableRealtimeConfigFile("table-config-devices.json")
                .build();
    }

    @Bean
    public PinotConfig logsPinotTable() {
        return PinotConfig.builder()
                .name("logs")
                .schemaFile("schema-logs.json")
                .tableRealtimeConfigFile("table-config-logs-realtime.json")
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = "openframe.audit.enabled", havingValue = "true")
    public PinotConfig auditEventsPinotTable() {
        return PinotConfig.builder()
                .name("audit_events")
                .schemaFile("schema-audit-events.json")
                .tableRealtimeConfigFile("table-config-audit-events-realtime.json")
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = {"openframe.audit.enabled", "pinot.tables.audit-sign-ins.enabled"},
            havingValue = "true")
    public PinotConfig auditSignInsPinotTable() {
        return PinotConfig.builder()
                .name("audit_sign_ins")
                .schemaFile("schema-audit-sign-ins.json")
                .tableRealtimeConfigFile("table-config-audit-sign-ins-realtime.json")
                .build();
    }
}
