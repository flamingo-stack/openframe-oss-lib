package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class HostDiskEncryptionRowTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void read_keyStored_readsTheRequirementAndTheKey() {
        HostDiskEncryptionRow row = read("""
                {"payload":{"op":"u","source":{"table":"openframe_host_disk_encryption","ts_ms":1796160000000},
                "after":{"host_id":31,"team_id":12,"required":1,"client_error":"",
                "key_stored_at":"2026-12-14T08:00:00Z","key_protector_id":"{A1B2}",
                "updated_at":"2026-12-14T08:00:00.000500Z"}}}
                """);

        assertThat(row.isRequired()).isTrue();
        assertThat(row.isDeleted()).isFalse();
        assertThat(row.getKeyStoredAt()).isEqualTo(Instant.parse("2026-12-14T08:00:00Z"));
        assertThat(row.getKeyProtectorId()).isEqualTo("{A1B2}");
        assertThat(row.getUpdatedAt()).isEqualTo(Instant.parse("2026-12-14T08:00:00.000500Z"));
    }

    @Test
    void read_deletedInTheMillisecondOfItsLastUpdate_ordersAfterThatUpdate() {
        HostDiskEncryptionRow row = read("""
                {"payload":{"op":"d","source":{"table":"openframe_host_disk_encryption","ts_ms":1797235200000},
                "before":{"host_id":31,"team_id":12,"required":1,
                "updated_at":"2026-12-14T08:00:00.000500Z"}}}
                """);

        assertThat(row.isDeleted()).isTrue();
        assertThat(row.getUpdatedAt()).isEqualTo(Instant.parse("2026-12-14T08:00:00.000501Z"));
    }

    @Test
    void read_deletedLater_ordersAtTheDeleteTime() {
        HostDiskEncryptionRow row = read("""
                {"payload":{"op":"d","source":{"table":"openframe_host_disk_encryption","ts_ms":1796160000000},
                "before":{"host_id":31,"team_id":12,"required":1,"updated_at":"2026-11-30T08:00:00Z"}}}
                """);

        assertThat(row.getUpdatedAt()).isEqualTo(Instant.ofEpochMilli(1796160000000L));
    }

    private static HostDiskEncryptionRow read(String json) {
        CommonDebeziumMessage message = MAPPER.readValue(json, CommonDebeziumMessage.class);
        return HostDiskEncryptionRow.read(message).orElseThrow();
    }
}
