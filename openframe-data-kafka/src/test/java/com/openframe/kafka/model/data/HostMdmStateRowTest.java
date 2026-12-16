package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class HostMdmStateRowTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant SOURCE_TIME = Instant.ofEpochMilli(1796160000000L);

    @Test
    void read_enrolledHostWithBitLocker_readsEveryFactAndTheRowTime() {
        // setup
        CommonDebeziumMessage update = message("openframe_host_mdm", "u", "after", """
                {"host_id":31,"team_id":12,"mdm_enrolled":1,"mdm_name":"Fleet","is_server":0,
                "windows_edition_id":"Professional","enroll_error":"","bitlocker_conversion_status":2,
                "bitlocker_protection_status":1,"last_mdm_checkin_at":"2026-12-15T10:00:00.250Z",
                "updated_at":"2026-12-15T10:00:01.500Z"}""");

        // execution
        HostMdmStateRow row = HostMdmStateRow.read(update).orElseThrow();

        // verifications
        assertThat(row).extracting(HostMdmStateRow::getTeamId, HostMdmStateRow::getFleetHostId,
                        HostMdmStateRow::getEnrolled, HostMdmStateRow::getMdmName, HostMdmStateRow::getServer,
                        HostMdmStateRow::getEditionId, HostMdmStateRow::getBitLockerConversionStatus,
                        HostMdmStateRow::getBitLockerProtectionStatus)
                .containsExactly(12L, 31L, true, "Fleet", false, "Professional", 2, 1);
        assertThat(row.getLastCheckInAt()).isEqualTo(Instant.parse("2026-12-15T10:00:00.250Z"));
        assertThat(row.getUpdatedAt()).isEqualTo(Instant.parse("2026-12-15T10:00:01.500Z"));
    }

    @Test
    void read_hostNotReportedYet_keepsUnknownFactsNullAndFallsBackToTheSourceTime() {
        CommonDebeziumMessage snapshot = message("openframe_host_mdm", "r", "after",
                "{\"host_id\":31,\"team_id\":12,\"mdm_name\":\"\",\"enroll_error\":\"\"}");

        HostMdmStateRow row = HostMdmStateRow.read(snapshot).orElseThrow();

        assertThat(row.getEnrolled()).isNull();
        assertThat(row.getServer()).isNull();
        assertThat(row.getBitLockerProtectionStatus()).isNull();
        assertThat(row.getUpdatedAt()).isEqualTo(SOURCE_TIME);
    }

    @Test
    void read_deletedRowNoTeamOrAnotherTable_isNotRead() {
        String fields = "{\"host_id\":31,\"team_id\":12,\"mdm_enrolled\":1}";

        assertThat(HostMdmStateRow.read(message("openframe_host_mdm", "d", "before", fields))).isEmpty();
        assertThat(HostMdmStateRow.read(message("openframe_host_mdm", "u", "after",
                "{\"host_id\":31,\"mdm_enrolled\":1}"))).isEmpty();
        assertThat(HostMdmStateRow.read(message("host_mdm", "u", "after", fields))).isEmpty();
    }

    @Test
    void readDiskEncryption_deletedRow_isReadAsDeletedAtTheSourceTime() {
        // setup
        String fields = """
                {"host_id":31,"team_id":12,"required":1,"client_error":"","key_stored_at":"2026-11-30T08:00:00Z",
                "key_protector_id":"{0D1A2B3C-0000-4000-8000-000000000001}","updated_at":"2026-11-30T08:00:00Z"}""";

        // execution
        HostDiskEncryptionRow stored = HostDiskEncryptionRow.read(
                message("openframe_host_disk_encryption", "u", "after", fields)).orElseThrow();
        HostDiskEncryptionRow deleted = HostDiskEncryptionRow.read(
                message("openframe_host_disk_encryption", "d", "before", fields)).orElseThrow();

        // verifications
        assertThat(stored.isRequired()).isTrue();
        assertThat(stored.isDeleted()).isFalse();
        assertThat(stored.getKeyStoredAt()).isEqualTo(Instant.parse("2026-11-30T08:00:00Z"));
        assertThat(stored.getKeyProtectorId()).isEqualTo("{0D1A2B3C-0000-4000-8000-000000000001}");
        assertThat(stored.getUpdatedAt()).isEqualTo(Instant.parse("2026-11-30T08:00:00Z"));
        assertThat(deleted.isDeleted()).isTrue();
        assertThat(deleted.getUpdatedAt()).isEqualTo(SOURCE_TIME);
    }

    private static CommonDebeziumMessage message(String table, String operation, String side, String fields) {
        String text = """
                {"payload":{"op":"%s","ts_ms":1796160001000,
                "source":{"table":"%s","ts_ms":1796160000000,"file":"mysql-bin.000012","pos":454,"row":0},
                "%s":%s}}
                """.formatted(operation, table, side, fields);
        return MAPPER.readValue(text, CommonDebeziumMessage.class);
    }
}
