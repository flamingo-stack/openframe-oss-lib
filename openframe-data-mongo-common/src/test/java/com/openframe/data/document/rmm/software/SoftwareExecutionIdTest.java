package com.openframe.data.document.rmm.software;

import com.openframe.data.document.packagesearch.PackageManagerType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class SoftwareExecutionIdTest {

    private static final Instant RUN_AT = Instant.parse("2026-12-21T09:00:00Z");

    @Test
    @DisplayName("the same run of a schedule's package always gets the same id")
    void forScheduleRun_sameRun_sameId() {
        assertThat(SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.BREW, "slack"))
                .isEqualTo(SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.BREW, "slack"));
    }

    @Test
    @DisplayName("another run, schedule, manager or package gets another id")
    void forScheduleRun_anyPartDiffers_otherId() {
        String id = SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.BREW, "slack");

        assertThat(SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT.plusSeconds(3600), PackageManagerType.BREW, "slack"))
                .isNotEqualTo(id);
        assertThat(SoftwareExecutionId.forScheduleRun("ss-2", RUN_AT, PackageManagerType.BREW, "slack")).isNotEqualTo(id);
        assertThat(SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.WINGET, "slack")).isNotEqualTo(id);
        assertThat(SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.BREW, "zoom")).isNotEqualTo(id);
    }

    @Test
    @DisplayName("a schedule run's id differs from the bundle and auto-update ids of the same package")
    void forScheduleRun_differsFromOtherKinds() {
        String id = SoftwareExecutionId.forScheduleRun("x", RUN_AT, PackageManagerType.BREW, "slack");

        assertThat(id).isNotEqualTo(SoftwareExecutionId.forBundle("x", PackageManagerType.BREW, "slack"));
        assertThat(id).isNotEqualTo(SoftwareExecutionId.forAutoUpdate("x", PackageManagerType.BREW, "slack", "1.0"));
    }
}
