package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class FleetHostRowChangeTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TABLE = "openframe_host_mdm";

    @Test
    void read_rowWithoutUpdatedAtAndNoSourceTime_ordersAtTheEmitTime() {
        FleetHostRowChange change = read("""
                {"payload":{"op":"r","ts_ms":1796160001000,"source":{"table":"openframe_host_mdm","ts_ms":0},
                "after":{"host_id":31,"team_id":12}}}
                """);

        assertThat(change.changedAt()).isEqualTo(Instant.ofEpochMilli(1796160001000L));
        assertThat(change.deleted()).isFalse();
    }

    @Test
    void read_noTimeAnywhere_isNotRead() {
        assertThat(FleetHostRowChange.read(message("""
                {"payload":{"op":"u","ts_ms":0,"source":{"table":"openframe_host_mdm","ts_ms":0},
                "after":{"host_id":31,"team_id":12}}}
                """), TABLE)).isEmpty();
    }

    @Test
    void read_unknownOperationOrNoRowTime_isNotRead() {
        assertThat(FleetHostRowChange.read(message("""
                {"payload":{"op":"t","source":{"table":"openframe_host_mdm","ts_ms":1796160000000},
                "after":{"host_id":31,"team_id":12}}}
                """), TABLE)).isEmpty();
        assertThat(FleetHostRowChange.read(message("""
                {"payload":{"op":"u","source":{"table":"openframe_host_mdm"},"after":{"host_id":31,"team_id":12}}}
                """), TABLE)).isEmpty();
    }

    @Test
    void read_noRowOnTheChangedSide_isNotRead() {
        assertThat(FleetHostRowChange.read(message("""
                {"payload":{"op":"d","source":{"table":"openframe_host_mdm","ts_ms":1796160000000},
                "after":{"host_id":31,"team_id":12}}}
                """), TABLE)).isEmpty();
        assertThat(FleetHostRowChange.read(null, TABLE)).isEmpty();
    }

    private static FleetHostRowChange read(String json) {
        return FleetHostRowChange.read(message(json), TABLE).orElseThrow();
    }

    private static CommonDebeziumMessage message(String json) {
        return MAPPER.readValue(json, CommonDebeziumMessage.class);
    }
}
