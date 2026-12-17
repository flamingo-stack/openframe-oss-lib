package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class WindowsProfileStatusRowTest {

    private static final String PROFILE = "w36c53171-ce7e-44a7-a24c-9fb50b8503b6";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void read_statusAndDeletionFromDebezium_preservesFenceAndSourceOrder() {
        // setup
        CommonDebeziumMessage update = message("u", true, 454, 0,
                "{\"team_id\":12,\"host_id\":31,\"profile_uuid\":\"%s\","
                        + "\"profile_name\":\"Storage Settings\",\"operation_type\":\"install\","
                        + "\"status\":\"failed\",\"detail\":\"PC refused the setting\"}");
        CommonDebeziumMessage delete = message("d", false, 454, 1,
                "{\"team_id\":12,\"host_id\":31,\"profile_uuid\":\"%s\",\"operation_type\":\"remove\"}");

        // execution
        WindowsProfileStatusRow failed = WindowsProfileStatusRow.read(update).orElseThrow();
        WindowsProfileStatusRow removed = WindowsProfileStatusRow.read(delete).orElseThrow();

        // verifications
        assertThat(failed.getTeamId()).isEqualTo(12);
        assertThat(failed)
                .extracting(WindowsProfileStatusRow::getFleetHostId, WindowsProfileStatusRow::getProfileUuid,
                        WindowsProfileStatusRow::getProfileName, WindowsProfileStatusRow::getStatus,
                        WindowsProfileStatusRow::getDetail, WindowsProfileStatusRow::getOccurredAt)
                .containsExactly(31L, PROFILE, "Storage Settings", "failed", "PC refused the setting",
                        Instant.ofEpochMilli(1796160000000L));
        assertThat(removed.isDeleted()).isTrue();
        assertThat(removed.getSourcePosition()).isGreaterThan(failed.getSourcePosition());
    }

    @Test
    void read_failedAndDeletedWithinTheSameSecond_preservesThePreciseFailureTime() {
        String row = "{\"team_id\":12,\"host_id\":31,\"profile_uuid\":\"%s\","
                + "\"operation_type\":\"install\",\"status\":\"failed\",\"updated_at\":1796160000500050}";
        WindowsProfileStatusRow failed = WindowsProfileStatusRow.read(message("u", true, 454, 0, row)).orElseThrow();
        WindowsProfileStatusRow removed = WindowsProfileStatusRow.read(message("d", false, 454, 1, row)).orElseThrow();

        Instant updatedAt = Instant.ofEpochSecond(1796160000, 500_050_000);
        assertThat(failed.getOccurredAt()).isEqualTo(updatedAt);
        assertThat(removed.getOccurredAt()).isEqualTo(updatedAt);
        assertThat(removed.getSourcePosition()).isGreaterThan(failed.getSourcePosition());
    }

    @Test
    void read_incrementalBackfill_keepsTheBinlogPositionAndSnapshotFlag() {
        // setup
        String row = "{\"team_id\":12,\"host_id\":31,\"profile_uuid\":\"%s\","
                + "\"operation_type\":\"install\",\"status\":\"verified\"}";
        CommonDebeziumMessage live = message("u", true, 454, 0, row);
        CommonDebeziumMessage recovered = message("r", true, 455, 0, row);
        CommonDebeziumMessage initial = message("r", true, 455, 0, row);
        recovered.getPayload().getSource().setSnapshot("incremental");
        initial.getPayload().getSource().setSnapshot("last");

        // execution
        WindowsProfileStatusRow update = WindowsProfileStatusRow.read(live).orElseThrow();
        WindowsProfileStatusRow recovery = WindowsProfileStatusRow.read(recovered).orElseThrow();
        WindowsProfileStatusRow bootstrap = WindowsProfileStatusRow.read(initial).orElseThrow();

        // verifications
        assertThat(recovery.isSnapshot()).isTrue();
        assertThat(recovery.getSourcePosition()).isGreaterThan(update.getSourcePosition())
                .endsWith(":0000000000000000455:0000000000");
        assertThat(bootstrap.getSourcePosition()).isEqualTo("snapshot");
    }

    @Test
    void read_unattributedStatusAndNonSnapshotWithoutPosition_areRejected() {
        // setup
        CommonDebeziumMessage ambiguous = message("u", true, 455, 0,
                "{\"team_id\":12,\"profile_uuid\":\"%s\",\"status\":\"failed\"}");
        CommonDebeziumMessage malformed = message("u", true, 455, 0,
                "{\"team_id\":12,\"host_id\":31,\"profile_uuid\":\"%s\",\"status\":\"failed\"}");
        malformed.getPayload().getSource().setBinlogFile(null);

        // execution
        var noHost = WindowsProfileStatusRow.read(ambiguous);
        var noPosition = WindowsProfileStatusRow.read(malformed);

        // verifications
        assertThat(noHost).isEmpty();
        assertThat(noPosition).isEmpty();
    }

    private CommonDebeziumMessage message(String operation, boolean useAfter, long position, int row, String fields) {
        String text = """
                {"payload":{"op":"%s","ts_ms":1796160001000,
                "source":{"table":"host_mdm_windows_profiles","ts_ms":1796160000000,
                "file":"mysql-bin.000012","pos":%d,"row":%d},"%s":%s}}
                """.formatted(operation, position, row, useAfter ? "after" : "before", fields.formatted(PROFILE));
        return MAPPER.readValue(text, CommonDebeziumMessage.class);
    }
}
