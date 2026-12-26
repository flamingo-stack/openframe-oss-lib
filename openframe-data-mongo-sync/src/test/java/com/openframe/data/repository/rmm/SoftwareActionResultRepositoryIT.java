package com.openframe.data.repository.rmm;

import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareActionKind;
import com.openframe.data.document.rmm.software.SoftwareActionResult;
import com.openframe.data.document.rmm.software.SoftwareActionStatus;
import com.openframe.data.document.rmm.software.SoftwareBundleMode;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.RmmIntegrationTestApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = RmmIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class SoftwareActionResultRepositoryIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "tenant-1";
    private static final String RUN = "run-1";
    private static final Instant RUN_AT = Instant.parse("2026-12-21T09:00:00Z");
    private static final Instant CREATED = Instant.parse("2026-12-21T09:00:05Z");

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private SoftwareActionResultRepository repository;

    @BeforeEach
    void clean() {
        mongoTemplate.dropCollection(SoftwareActionResult.class);
    }

    @Test
    @DisplayName("the first devices of a run create its row with the run's fields, devices, customers and count")
    void addMachines_noRow_insertsTheRun() {
        repository.addMachines(run(), List.of("m-1", "m-2"), List.of("org-a"));

        SoftwareActionResult saved = repository.findByTenantIdAndExecutionId(TENANT, RUN).orElseThrow();
        assertThat(saved.getId()).isEqualTo(RUN);
        assertThat(saved.getAction()).isEqualTo(SoftwareAction.INSTALL);
        assertThat(saved.getKind()).isEqualTo(SoftwareActionKind.INSTALL);
        assertThat(saved.getPackageManager()).isEqualTo(PackageManagerType.BREW);
        assertThat(saved.getPackageName()).isEqualTo("slack");
        assertThat(saved.getStatus()).isEqualTo(SoftwareActionStatus.IN_PROGRESS);
        assertThat(saved.getMode()).isEqualTo(SoftwareBundleMode.SCHEDULED);
        assertThat(saved.getScheduleId()).isEqualTo("ss-1");
        assertThat(saved.getScheduledAt()).isEqualTo(RUN_AT);
        assertThat(saved.getCreatedAt()).isEqualTo(CREATED);
        assertThat(saved.getInitiatedBy()).isEqualTo("user-1");
        assertThat(saved.getMachineIds()).containsExactlyInAnyOrder("m-1", "m-2");
        assertThat(saved.getOrganizationIds()).containsExactly("org-a");
        assertThat(saved.getTotalMachineCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("later devices join the row once each and keep what the row already holds, a scheduled bundle's status included")
    void addMachines_existingRow_addsOnlyNewDevicesAndKeepsItsFields() {
        mongoTemplate.save(SoftwareActionResult.builder()
                .id(RUN).tenantId(TENANT).executionId(RUN).status(SoftwareActionStatus.SCHEDULED)
                .scheduledAt(RUN_AT.minus(1, ChronoUnit.HOURS))
                .machineIds(List.of("m-1")).organizationIds(List.of("org-a")).totalMachineCount(1).build());

        repository.addMachines(run(), List.of("m-1", "m-2"), List.of("org-a", "org-b"));

        SoftwareActionResult saved = repository.findByTenantIdAndExecutionId(TENANT, RUN).orElseThrow();
        assertThat(saved.getMachineIds()).containsExactlyInAnyOrder("m-1", "m-2");
        assertThat(saved.getOrganizationIds()).containsExactlyInAnyOrder("org-a", "org-b");
        assertThat(saved.getTotalMachineCount()).isEqualTo(2);
        assertThat(saved.getStatus()).isEqualTo(SoftwareActionStatus.SCHEDULED);
        assertThat(saved.getScheduledAt()).isEqualTo(RUN_AT.minus(1, ChronoUnit.HOURS));
    }

    @Test
    @DisplayName("devices of one run added at the same moment all land on its one row")
    void addMachines_concurrentDevices_noneLost() {
        List<CompletableFuture<Void>> adds = IntStream.range(0, 20)
                .mapToObj(i -> CompletableFuture.runAsync(() ->
                        repository.addMachines(run(), List.of("m-" + i), List.of("org-" + (i % 3)))))
                .toList();
        adds.forEach(CompletableFuture::join);

        SoftwareActionResult saved = repository.findByTenantIdAndExecutionId(TENANT, RUN).orElseThrow();
        assertThat(saved.getMachineIds()).hasSize(20);
        assertThat(saved.getTotalMachineCount()).isEqualTo(20);
        assertThat(saved.getOrganizationIds()).containsExactlyInAnyOrder("org-0", "org-1", "org-2");
        assertThat(mongoTemplate.count(new Query(), SoftwareActionResult.class))
                .isEqualTo(1);
    }

    private static SoftwareActionResult run() {
        return SoftwareActionResult.builder()
                .id(RUN).tenantId(TENANT).executionId(RUN)
                .action(SoftwareAction.INSTALL).kind(SoftwareActionKind.INSTALL)
                .packageManager(PackageManagerType.BREW).packageName("slack")
                .status(SoftwareActionStatus.IN_PROGRESS).mode(SoftwareBundleMode.SCHEDULED)
                .scheduleId("ss-1").scheduledAt(RUN_AT).initiatedBy("user-1").createdAt(CREATED)
                .build();
    }
}
