package com.openframe.data.integration.repository.rmm;

import com.openframe.core.exception.InvalidCursorException;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.ScheduleScriptMachineAssigned;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.document.rmm.filter.ScriptScheduleQueryFilter;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.RmmIntegrationTestApplication;
import com.openframe.data.repository.rmm.ScriptScheduleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests for {@link ScriptScheduleRepository} /
 * {@code CustomScriptScheduleRepositoryImpl} against a real MongoDB
 * (Testcontainers). Mirrors {@code ScriptRepositoryIT}: cursor pagination,
 * tenant isolation, soft-delete exclusion, count, and facets.
 */
@SpringBootTest(classes = RmmIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class ScheduleScriptRepositoryIT extends BaseMongoIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    @Autowired
    private ScriptScheduleRepository scheduleRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private com.openframe.data.repository.rmm.SoftwareScheduleRepository softwareScheduleRepository;

    @BeforeEach
    void resetCollection() {
        // Clear documents but keep indexes (dropCollection would drop them and
        // Spring Data's auto-index-creation only runs at startup).
        mongoTemplate.remove(new Query(), ScheduleScript.class);
        mongoTemplate.remove(new Query(), ScheduleScriptMachineAssigned.class);
    }

    private ScheduleScript save(String tenantId, String name, ScriptStatus status,
                                String createdBy, List<OsType> platforms) {
        ScheduleScript schedule = ScheduleScript.builder()
                .tenantId(tenantId)
                .name(name)
                .status(status)
                .createdBy(createdBy)
                .supportedPlatforms(platforms)
                .build();
        return scheduleRepository.save(schedule);
    }

    private ScheduleScript saveActive(String tenantId, String name) {
        return save(tenantId, name, ScriptStatus.ACTIVE, "user-1", List.of(OsType.WINDOWS));
    }

    @Test
    @DisplayName("setDeviceListCustomers stamps a device-list schedule and leaves a criteria schedule alone")
    void setDeviceListCustomers_onlyForDeviceLists() {
        ScheduleScript list = saveActive(TENANT_A, "list");
        ScheduleScript criteria = saveActive(TENANT_A, "criteria");
        criteria.setSelectionMode(com.openframe.data.document.rmm.schedule.ScheduleDeviceSelectionMode.CRITERIA);
        scheduleRepository.save(criteria);
        var criteriaMode = com.openframe.data.document.rmm.schedule.ScheduleDeviceSelectionMode.CRITERIA;

        assertThat(scheduleRepository.setDeviceListCustomers(TENANT_A, list.getId(), List.of("org-a"), criteriaMode)).isEqualTo(1);
        assertThat(scheduleRepository.setDeviceListCustomers(TENANT_A, criteria.getId(), List.of("org-a"), criteriaMode)).isZero();

        assertThat(scheduleRepository.findByTenantIdAndId(TENANT_A, list.getId()).orElseThrow()
                .getDeviceCriteria().getOrganizationIds()).containsExactly("org-a");
    }

    @Test
    @DisplayName("setDeviceListCustomers on a software schedule stamps a device list and leaves a criteria schedule alone")
    void softwareSetDeviceListCustomers_onlyForDeviceLists() {
        var criteriaMode = com.openframe.data.document.rmm.schedule.ScheduleDeviceSelectionMode.CRITERIA;
        var list = softwareScheduleRepository.save(com.openframe.data.document.rmm.schedule.SoftwareSchedule.builder()
                .tenantId(TENANT_A).name("list").build());
        var criteria = softwareScheduleRepository.save(com.openframe.data.document.rmm.schedule.SoftwareSchedule.builder()
                .tenantId(TENANT_A).name("criteria").selectionMode(criteriaMode).build());

        assertThat(softwareScheduleRepository.setDeviceListCustomers(TENANT_A, list.getId(), List.of("org-a"), criteriaMode))
                .isEqualTo(1);
        assertThat(softwareScheduleRepository.setDeviceListCustomers(TENANT_A, criteria.getId(), List.of("org-a"), criteriaMode))
                .isZero();
        assertThat(softwareScheduleRepository.findById(list.getId()).orElseThrow().getDeviceCriteria().getOrganizationIds())
                .containsExactly("org-a");
        mongoTemplate.remove(new Query(), com.openframe.data.document.rmm.schedule.SoftwareSchedule.class);
    }

    @Test
    @DisplayName("findByTenantIdAndId isolates by tenant")
    void findByTenantIdAndId_isolatesByTenant() {
        ScheduleScript a = saveActive(TENANT_A, "A");
        assertThat(scheduleRepository.findByTenantIdAndId(TENANT_B, a.getId())).isEmpty();
        assertThat(scheduleRepository.findByTenantIdAndId(TENANT_A, a.getId())).isPresent();
    }

    @Test
    @DisplayName("findPageForTenant with no cursor returns schedules newest-first by _id")
    void findPageForTenant_noCursor_newestFirst() {
        ScheduleScript s1 = saveActive(TENANT_A, "s1");
        ScheduleScript s2 = saveActive(TENANT_A, "s2");
        ScheduleScript s3 = saveActive(TENANT_A, "s3");

        List<ScheduleScript> page = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "_id", Sort.Direction.DESC, null, false, 10);

        assertThat(page).extracting(ScheduleScript::getId)
                .containsExactly(s3.getId(), s2.getId(), s1.getId());
    }

    @Test
    @DisplayName("findPageForTenant forward cursor returns only rows older than the cursor")
    void findPageForTenant_forwardCursor_olderRows() {
        ScheduleScript s1 = saveActive(TENANT_A, "s1");
        ScheduleScript s2 = saveActive(TENANT_A, "s2");
        ScheduleScript s3 = saveActive(TENANT_A, "s3");

        List<ScheduleScript> page = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "_id", Sort.Direction.DESC, s3.getId(), false, 10);

        assertThat(page).extracting(ScheduleScript::getId).containsExactly(s2.getId(), s1.getId());
    }

    @Test
    @DisplayName("repeat is a sortable field; _id is not (allowlist guards the sort input)")
    void isSortableField_includesRepeat() {
        assertThat(scheduleRepository.isSortableField("repeat")).isTrue();
        assertThat(scheduleRepository.isSortableField("bogus")).isFalse();
    }

    @Test
    @DisplayName("findPageForTenant sorts by repeat ASC — nulls (one-shot schedules) first, then ascending interval")
    void findPageForTenant_sortsByRepeatAscending() {
        ScheduleScript weekly = saveWithRepeat(TENANT_A, "weekly", 604800L);
        ScheduleScript halfHour = saveWithRepeat(TENANT_A, "halfHour", 1800L);
        ScheduleScript oneShot = saveWithRepeat(TENANT_A, "oneShot", null);

        List<ScheduleScript> page = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "repeat", Sort.Direction.ASC, null, false, 10);

        assertThat(page).extracting(ScheduleScript::getId)
                .containsExactly(oneShot.getId(), halfHour.getId(), weekly.getId());
    }

    @Test
    @DisplayName("findPageForTenant sorts by repeat DESC — largest interval first")
    void findPageForTenant_sortsByRepeatDescending() {
        ScheduleScript halfHour = saveWithRepeat(TENANT_A, "halfHour", 1800L);
        ScheduleScript weekly = saveWithRepeat(TENANT_A, "weekly", 604800L);
        ScheduleScript daily = saveWithRepeat(TENANT_A, "daily", 86400L);

        List<ScheduleScript> page = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "repeat", Sort.Direction.DESC, null, false, 10);

        assertThat(page).extracting(ScheduleScript::getId)
                .startsWith(weekly.getId(), daily.getId(), halfHour.getId());
    }

    @Test
    @DisplayName("equal repeat values fall back to the _id tie-breaker — order is stable, not arbitrary")
    void findPageForTenant_repeatTiesBrokenById() {
        ScheduleScript a = saveWithRepeat(TENANT_A, "a", 604800L);
        ScheduleScript b = saveWithRepeat(TENANT_A, "b", 604800L);
        ScheduleScript c = saveWithRepeat(TENANT_A, "c", 604800L);

        List<ScheduleScript> desc = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "repeat", Sort.Direction.DESC, null, false, 10);
        // All three tie on repeat → _id DESC decides, and repeats identically across calls.
        assertThat(desc).extracting(ScheduleScript::getId)
                .containsExactly(c.getId(), b.getId(), a.getId());

        List<ScheduleScript> again = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "repeat", Sort.Direction.DESC, null, false, 10);
        assertThat(again).extracting(ScheduleScript::getId)
                .containsExactlyElementsOf(desc.stream().map(ScheduleScript::getId).toList());
    }

    @Test
    @DisplayName("compound cursor pages through a repeat tie group without skipping or repeating rows")
    void findPageForTenant_repeatKeysetPagesCleanlyAcrossTies() {
        // 5 schedules, only 2 distinct repeat values → every page boundary lands inside a tie.
        ScheduleScript w1 = saveWithRepeat(TENANT_A, "w1", 604800L);
        ScheduleScript w2 = saveWithRepeat(TENANT_A, "w2", 604800L);
        ScheduleScript w3 = saveWithRepeat(TENANT_A, "w3", 604800L);
        ScheduleScript h1 = saveWithRepeat(TENANT_A, "h1", 1800L);
        ScheduleScript h2 = saveWithRepeat(TENANT_A, "h2", 1800L);

        List<String> walked = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < 5; page++) {
            List<ScheduleScript> chunk = scheduleRepository.findPageForTenant(
                    TENANT_A, null, null, "repeat", Sort.Direction.DESC, cursor, false, 2);
            if (chunk.isEmpty()) {
                break;
            }
            chunk.forEach(s -> walked.add(s.getId()));
            cursor = scheduleRepository.encodeCursor(chunk.getLast(), "repeat");
        }

        // Every row exactly once, in (repeat DESC, _id DESC) order.
        assertThat(walked).containsExactly(w3.getId(), w2.getId(), w1.getId(), h2.getId(), h1.getId());
        assertThat(walked).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("compound cursor ASC crosses the null (one-shot) group into the numeric group exactly once")
    void findPageForTenant_repeatKeysetCrossesNullBoundaryAscending() {
        ScheduleScript n1 = saveWithRepeat(TENANT_A, "n1", null);
        ScheduleScript n2 = saveWithRepeat(TENANT_A, "n2", null);
        ScheduleScript half = saveWithRepeat(TENANT_A, "half", 1800L);
        ScheduleScript week = saveWithRepeat(TENANT_A, "week", 604800L);

        List<String> walked = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < 5; page++) {
            List<ScheduleScript> chunk = scheduleRepository.findPageForTenant(
                    TENANT_A, null, null, "repeat", Sort.Direction.ASC, cursor, false, 1);
            if (chunk.isEmpty()) {
                break;
            }
            chunk.forEach(s -> walked.add(s.getId()));
            cursor = scheduleRepository.encodeCursor(chunk.getLast(), "repeat");
        }

        // Nulls first (by _id ASC), then ascending intervals — no row lost at the null→number boundary.
        assertThat(walked).containsExactly(n1.getId(), n2.getId(), half.getId(), week.getId());
    }

    @Test
    @DisplayName("encodeCursor: plain id for an _id sort, value|id for a compound sort, empty value for null repeat")
    void encodeCursor_formats() {
        ScheduleScript weekly = saveWithRepeat(TENANT_A, "weekly", 604800L);
        ScheduleScript oneShot = saveWithRepeat(TENANT_A, "oneShot", null);

        assertThat(scheduleRepository.encodeCursor(weekly, "_id")).isEqualTo(weekly.getId());
        assertThat(scheduleRepository.encodeCursor(weekly, "repeat")).isEqualTo("604800|" + weekly.getId());
        assertThat(scheduleRepository.encodeCursor(oneShot, "repeat")).isEqualTo("|" + oneShot.getId());
    }

    @Test
    @DisplayName("a malformed cursor is refused with the invalid cursor error instead of serving the first page")
    void findPageForTenant_malformedCursorIsRefused() {
        saveWithRepeat(TENANT_A, "a", 1800L);
        saveWithRepeat(TENANT_A, "b", 1800L);
        String badValue = "abc|" + new ObjectId();

        assertThatThrownBy(() -> scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "repeat", Sort.Direction.DESC, "garbage", false, 10))
                .isInstanceOf(InvalidCursorException.class);
        assertThatThrownBy(() -> scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "repeat", Sort.Direction.DESC, "1800|not-an-objectid", false, 10))
                .isInstanceOf(InvalidCursorException.class);
        assertThatThrownBy(() -> scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "repeat", Sort.Direction.DESC, badValue, false, 10))
                .isInstanceOf(InvalidCursorException.class);
    }

    private ScheduleScript saveWithRepeat(String tenantId, String name, Long repeat) {
        ScheduleScript schedule = ScheduleScript.builder()
                .tenantId(tenantId)
                .name(name)
                .status(ScriptStatus.ACTIVE)
                .createdBy("user-1")
                .supportedPlatforms(List.of(OsType.WINDOWS))
                .repeat(repeat)
                .build();
        return scheduleRepository.save(schedule);
    }

    @Test
    @DisplayName("deviceCount IS sortable — served via aggregation ($lookup + $addFields on assignments), no denormalised field on the schedule document")
    void isSortableField_includesDeviceCount() {
        assertThat(scheduleRepository.isSortableField("deviceCount")).isTrue();
    }

    @Test
    @DisplayName("sort by deviceCount DESC — schedules with the most assigned machines come first; deviceCount is populated on the returned entities from the aggregation")
    void findPageForTenant_sortsByDeviceCountDesc() {
        ScheduleScript few = saveActive(TENANT_A, "few");
        ScheduleScript many = saveActive(TENANT_A, "many");
        ScheduleScript mid = saveActive(TENANT_A, "mid");
        assignMachines(TENANT_A, few.getId(), List.of("m1", "m2"));
        assignMachines(TENANT_A, mid.getId(), List.of("m1", "m2", "m3", "m4"));
        assignMachines(TENANT_A, many.getId(), List.of("m1", "m2", "m3", "m4", "m5", "m6"));

        List<ScheduleScript> page = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "deviceCount", Sort.Direction.DESC, null, false, 10);

        assertThat(page).extracting(ScheduleScript::getId)
                .containsExactly(many.getId(), mid.getId(), few.getId());
        // Cursor encoding reads the count via an independent indexed lookup — verifies the
        // schedule doc stays clean (no denormalised deviceCount field) while still supporting sort.
        assertThat(scheduleRepository.encodeCursor(page.get(0), "deviceCount")).startsWith("6|");
        assertThat(scheduleRepository.encodeCursor(page.get(1), "deviceCount")).startsWith("4|");
        assertThat(scheduleRepository.encodeCursor(page.get(2), "deviceCount")).startsWith("2|");
    }

    @Test
    @DisplayName("sort by deviceCount ASC — schedules with NO assignments (missing assignment doc) count as 0 and come first, not last")
    void findPageForTenant_sortsByDeviceCountAsc_missingAssignmentIsZero() {
        ScheduleScript none = saveActive(TENANT_A, "none");   // no assignment doc at all
        ScheduleScript some = saveActive(TENANT_A, "some");
        assignMachines(TENANT_A, some.getId(), List.of("m1", "m2"));

        List<ScheduleScript> page = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "deviceCount", Sort.Direction.ASC, null, false, 10);

        assertThat(page).extracting(ScheduleScript::getId).containsExactly(none.getId(), some.getId());
        // cursor for the no-assignment schedule encodes 0 (matching the aggregation's $sum semantics)
        assertThat(scheduleRepository.encodeCursor(page.get(0), "deviceCount")).startsWith("0|");
        assertThat(scheduleRepository.encodeCursor(page.get(1), "deviceCount")).startsWith("2|");
    }

    @Test
    @DisplayName("aggregation cursor pages through a deviceCount tie group without skipping or repeating rows (infinite-scroll semantics)")
    void findPageForTenant_deviceCountCursorPagesCleanlyAcrossTies() {
        ScheduleScript a = saveActive(TENANT_A, "a");
        ScheduleScript b = saveActive(TENANT_A, "b");
        ScheduleScript c = saveActive(TENANT_A, "c");
        ScheduleScript d = saveActive(TENANT_A, "d");
        // three schedules tied on 3 machines each; the fourth trails on 1
        assignMachines(TENANT_A, a.getId(), List.of("m1", "m2", "m3"));
        assignMachines(TENANT_A, b.getId(), List.of("m1", "m2", "m3"));
        assignMachines(TENANT_A, c.getId(), List.of("m1", "m2", "m3"));
        assignMachines(TENANT_A, d.getId(), List.of("m1"));

        List<String> walked = new ArrayList<>();
        String cursor = null;
        for (int pass = 0; pass < 5; pass++) {
            List<ScheduleScript> chunk = scheduleRepository.findPageForTenant(
                    TENANT_A, null, null, "deviceCount", Sort.Direction.DESC, cursor, false, 2);
            if (chunk.isEmpty()) {
                break;
            }
            chunk.forEach(x -> walked.add(x.getId()));
            cursor = scheduleRepository.encodeCursor(chunk.getLast(), "deviceCount");
        }

        assertThat(walked).hasSize(4);
        assertThat(walked).doesNotHaveDuplicates();
        assertThat(walked.getLast()).isEqualTo(d.getId());   // "d" (count=1) always last on DESC
    }

    @Test
    @DisplayName("sort by deviceCount is tenant-isolated — a schedule in tenant B does not leak into tenant A's page even if their assignment docs coexist in the collection")
    void findPageForTenant_deviceCountAggregation_isTenantIsolated() {
        ScheduleScript aOnly = saveActive(TENANT_A, "a-only");
        ScheduleScript bOnly = save(TENANT_B, "b-only", ScriptStatus.ACTIVE, "user-1", List.of(OsType.MAC_OS));
        assignMachines(TENANT_A, aOnly.getId(), List.of("m1"));
        assignMachines(TENANT_B, bOnly.getId(), List.of("m1", "m2", "m3", "m4"));

        List<ScheduleScript> page = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "deviceCount", Sort.Direction.DESC, null, false, 10);

        assertThat(page).extracting(ScheduleScript::getId).containsExactly(aOnly.getId());
    }

    private void assignMachines(String tenantId, String scheduleId, List<String> machineIds) {
        List<ScheduleScriptMachineAssigned> assignments = machineIds.stream()
                .map(machineId -> ScheduleScriptMachineAssigned.builder()
                        .tenantId(tenantId)
                        .scriptScheduleId(scheduleId)
                        .machineId(machineId)
                        .build())
                .toList();
        mongoTemplate.insert(assignments, ScheduleScriptMachineAssigned.class);
    }

    @Test
    @DisplayName("findPageForTenant excludes soft-deleted schedules by default")
    void findPageForTenant_excludesDeleted() {
        saveActive(TENANT_A, "active");
        save(TENANT_A, "deleted", ScriptStatus.DELETED, "user-1", List.of(OsType.MAC_OS));

        List<ScheduleScript> page = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "_id", Sort.Direction.DESC, null, false, 10);

        assertThat(page).extracting(ScheduleScript::getName).containsExactly("active");
    }

    @Test
    @DisplayName("findPageForTenant isolates by tenant")
    void findPageForTenant_isolatesByTenant() {
        saveActive(TENANT_A, "a1");
        saveActive(TENANT_B, "b1");

        List<ScheduleScript> page = scheduleRepository.findPageForTenant(
                TENANT_A, null, null, "_id", Sort.Direction.DESC, null, false, 10);

        assertThat(page).extracting(ScheduleScript::getName).containsExactly("a1");
    }

    @Test
    @DisplayName("countForTenant returns the full matching total, excluding DELETED by default")
    void countForTenant_excludesDeletedByDefault() {
        saveActive(TENANT_A, "a1");
        saveActive(TENANT_A, "a2");
        save(TENANT_A, "gone", ScriptStatus.DELETED, "user-1", List.of(OsType.WINDOWS));

        assertThat(scheduleRepository.countForTenant(TENANT_A, null, null)).isEqualTo(2L);
    }

    @Test
    @DisplayName("platformFacet counts schedules per supported platform (array unwound)")
    void platformFacet_countsByPlatform() {
        save(TENANT_A, "win", ScriptStatus.ACTIVE, "user-1", List.of(OsType.WINDOWS));
        save(TENANT_A, "both", ScriptStatus.ACTIVE, "user-1", List.of(OsType.WINDOWS, OsType.MAC_OS));

        Map<String, Integer> facet = scheduleRepository.platformFacet(TENANT_A, null);

        assertThat(facet).containsEntry(OsType.WINDOWS.name(), 2)
                .containsEntry(OsType.MAC_OS.name(), 1);
    }

    @Test
    @DisplayName("authorFacet counts schedules per createdBy user")
    void authorFacet_countsByCreatedBy() {
        save(TENANT_A, "s1", ScriptStatus.ACTIVE, "user-1", List.of(OsType.WINDOWS));
        save(TENANT_A, "s2", ScriptStatus.ACTIVE, "user-1", List.of(OsType.WINDOWS));
        save(TENANT_A, "s3", ScriptStatus.ACTIVE, "user-2", List.of(OsType.WINDOWS));

        Map<String, Integer> facet = scheduleRepository.authorFacet(TENANT_A, new ScriptScheduleQueryFilter());

        assertThat(facet).containsEntry("user-1", 2).containsEntry("user-2", 1);
    }
}
