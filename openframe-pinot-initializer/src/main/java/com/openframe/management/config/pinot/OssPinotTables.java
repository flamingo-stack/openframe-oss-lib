package com.openframe.management.config.pinot;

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
}
