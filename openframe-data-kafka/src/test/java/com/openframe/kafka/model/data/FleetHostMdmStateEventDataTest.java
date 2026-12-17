package com.openframe.kafka.model.data;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class FleetHostMdmStateEventDataTest {

    private static final Instant UPDATED_AT = Instant.parse("2026-12-15T10:00:00Z");
    private static final Instant STORED_AT = Instant.parse("2026-12-14T08:00:00Z");

    @Test
    void of_hostMdmRow_carriesTheMdmFactsOfTheTenant() {
        HostMdmStateRow row = new HostMdmStateRow(12, 31, true, "Fleet", false, "Professional", "refused", 2, 1,
                UPDATED_AT, UPDATED_AT);

        FleetHostMdmStateEventData data = FleetHostMdmStateEventData.of(row, "tenant-a");

        assertThat(data.getKind()).isEqualTo(FleetHostMdmStateEventData.Kind.HOST_MDM);
        assertThat(data.getTenantId()).isEqualTo("tenant-a");
        assertThat(data.getFleetHostId()).isEqualTo(31);
        assertThat(data.getEnrolled()).isTrue();
        assertThat(data.getMdmName()).isEqualTo("Fleet");
        assertThat(data.getServer()).isFalse();
        assertThat(data.getEditionId()).isEqualTo("Professional");
        assertThat(data.getEnrollError()).isEqualTo("refused");
        assertThat(data.getBitLockerConversionStatus()).isEqualTo(2);
        assertThat(data.getBitLockerProtectionStatus()).isEqualTo(1);
        assertThat(data.getLastCheckInAt()).isEqualTo(UPDATED_AT);
        assertThat(data.getUpdatedAt()).isEqualTo(UPDATED_AT);
    }

    @Test
    void of_diskEncryptionRow_carriesTheRequirementAndTheKey() {
        HostDiskEncryptionRow row = new HostDiskEncryptionRow(12, 31, true, "TPM not ready", STORED_AT, "{A1B2}",
                UPDATED_AT, true);

        FleetHostMdmStateEventData data = FleetHostMdmStateEventData.of(row, "tenant-a");

        assertThat(data.getKind()).isEqualTo(FleetHostMdmStateEventData.Kind.DISK_ENCRYPTION);
        assertThat(data.getTenantId()).isEqualTo("tenant-a");
        assertThat(data.getFleetHostId()).isEqualTo(31);
        assertThat(data.isRequired()).isTrue();
        assertThat(data.getClientError()).isEqualTo("TPM not ready");
        assertThat(data.getKeyStoredAt()).isEqualTo(STORED_AT);
        assertThat(data.getKeyProtectorId()).isEqualTo("{A1B2}");
        assertThat(data.getUpdatedAt()).isEqualTo(UPDATED_AT);
        assertThat(data.isDeleted()).isTrue();
    }
}
