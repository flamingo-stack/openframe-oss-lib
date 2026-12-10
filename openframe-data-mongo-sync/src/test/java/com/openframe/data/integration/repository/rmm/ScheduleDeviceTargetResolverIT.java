package com.openframe.data.integration.repository.rmm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceCriteria;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceSelectionMode;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.ScheduleScriptMachineAssigned;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.ScheduleDeviceResolverIntegrationTestApplication;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.ScriptScheduleMachineAssignedRepository;
import com.openframe.data.service.rmm.ScheduleDeviceTargetResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;

import static com.openframe.data.document.rmm.script.OsType.WINDOWS;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for {@link ScheduleDeviceTargetResolver} against a real MongoDB (Testcontainers).
 * These lock the query semantics that unit tests with a mocked repository cannot see and that bite in
 * a real environment: case-insensitive {@code osType} matching (osType is lowercase, platform names
 * are upper), {@code DeviceType} enum serialisation, tenant scoping, the criteria/supportedPlatforms
 * intersection, missing-field behaviour, and that {@code findMachineIds} projects {@code machineId}
 * (not {@code _id}).
 */
@SpringBootTest(classes = ScheduleDeviceResolverIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class ScheduleDeviceTargetResolverIT extends BaseMongoIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    @Autowired
    private MachineRepository machineRepository;

    @Autowired
    private ScriptScheduleMachineAssignedRepository assignedRepository;

    @Autowired
    private ScheduleDeviceTargetResolver resolver;

    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void reset() {
        mongoTemplate.remove(new Query(), Machine.class);
        mongoTemplate.remove(new Query(), ScheduleScriptMachineAssigned.class);
    }

    @Test
    @DisplayName("CRITERIA: osType is matched case-insensitively against supportedPlatforms (lowercase 'windows' == WINDOWS)")
    void criteria_osTypeCaseInsensitive() {
        machine("m-win", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-mac", TENANT_A, "org-1", DeviceType.LAPTOP, OsType.MAC_OS);

        ScheduleScript schedule = criteria(List.of(WINDOWS), ScheduleDeviceCriteria.builder().build());

        assertThat(resolver.resolveTargetMachineIds(schedule)).containsExactly("m-win");
    }

    @Test
    @DisplayName("CRITERIA: deviceTypes filters by the Machine.type enum (stored as its name)")
    void criteria_deviceTypeFilter() {
        machine("m-lap", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-desk", TENANT_A, "org-1", DeviceType.DESKTOP, WINDOWS);

        ScheduleScript schedule = criteria(List.of(WINDOWS),
                ScheduleDeviceCriteria.builder().deviceTypes(List.of(DeviceType.LAPTOP)).build());

        assertThat(resolver.resolveTargetMachineIds(schedule)).containsExactly("m-lap");
    }

    @Test
    @DisplayName("CRITERIA: organizationIds scopes to the chosen customers")
    void criteria_organizationFilter() {
        machine("m1", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m2", TENANT_A, "org-2", DeviceType.LAPTOP, WINDOWS);

        ScheduleScript schedule = criteria(List.of(WINDOWS),
                ScheduleDeviceCriteria.builder().organizationIds(List.of("org-1")).build());

        assertThat(resolver.resolveTargetMachineIds(schedule)).containsExactly("m1");
    }

    @Test
    @DisplayName("CRITERIA: results are tenant-scoped — a matching device in another tenant does not leak in")
    void criteria_tenantIsolated() {
        machine("m-a", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-b", TENANT_B, "org-1", DeviceType.LAPTOP, WINDOWS);

        ScheduleScript schedule = criteria(List.of(WINDOWS), ScheduleDeviceCriteria.builder().build());

        assertThat(resolver.resolveTargetMachineIds(schedule)).containsExactly("m-a");
    }

    @Test
    @DisplayName("CRITERIA: an osTypes criterion narrows within supportedPlatforms")
    void criteria_osTypesNarrowsWithinSupported() {
        machine("m-win", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-mac", TENANT_A, "org-1", DeviceType.LAPTOP, OsType.MAC_OS);

        ScheduleScript schedule = criteria(List.of(WINDOWS, OsType.MAC_OS),
                ScheduleDeviceCriteria.builder().osTypes(List.of(WINDOWS)).build());

        assertThat(resolver.resolveTargetMachineIds(schedule)).containsExactly("m-win");
    }

    @Test
    @DisplayName("CRITERIA: an osTypes criterion disjoint from supportedPlatforms matches nothing (contradictory scope)")
    void criteria_contradictoryOsScope_matchesNothing() {
        machine("m-win", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-mac", TENANT_A, "org-1", DeviceType.LAPTOP, OsType.MAC_OS);

        ScheduleScript schedule = criteria(List.of(OsType.MAC_OS),
                ScheduleDeviceCriteria.builder().osTypes(List.of(WINDOWS)).build());

        assertThat(resolver.resolveTargetMachineIds(schedule)).isEmpty();
    }

    @Test
    @DisplayName("CRITERIA: a device with no osType is excluded once a platform scope applies (regex can't match a missing field)")
    void criteria_missingOsType_excludedUnderPlatformScope() {
        machine("m-known", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-null", TENANT_A, "org-1", DeviceType.LAPTOP, null);

        ScheduleScript schedule = criteria(List.of(WINDOWS), ScheduleDeviceCriteria.builder().build());

        assertThat(resolver.resolveTargetMachineIds(schedule)).containsExactly("m-known");
    }

    @Test
    @DisplayName("CRITERIA: customer + type + OS are ANDed — only the device satisfying all three matches")
    void criteria_allDimensionsAnded() {
        machine("hit", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("wrong-org", TENANT_A, "org-2", DeviceType.LAPTOP, WINDOWS);
        machine("wrong-type", TENANT_A, "org-1", DeviceType.SERVER, WINDOWS);
        machine("wrong-os", TENANT_A, "org-1", DeviceType.LAPTOP, OsType.MAC_OS);

        ScheduleScript schedule = criteria(List.of(WINDOWS, OsType.MAC_OS),
                ScheduleDeviceCriteria.builder()
                        .organizationIds(List.of("org-1"))
                        .deviceTypes(List.of(DeviceType.LAPTOP))
                        .osTypes(List.of(WINDOWS))
                        .build());

        assertThat(resolver.resolveTargetMachineIds(schedule)).containsExactly("hit");
    }

    @Test
    @DisplayName("CRITERIA: no supportedPlatforms and an empty rule matches every device in the tenant")
    void criteria_unconstrained_matchesAllInTenant() {
        machine("m-win", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-lin", TENANT_A, "org-2", DeviceType.SERVER, null);
        machine("m-other-tenant", TENANT_B, "org-1", DeviceType.LAPTOP, WINDOWS);

        ScheduleScript schedule = criteria(null, ScheduleDeviceCriteria.builder().build());

        assertThat(resolver.resolveTargetMachineIds(schedule)).containsExactlyInAnyOrder("m-win", "m-lin");
    }

    @Test
    @DisplayName("countCriteriaMachines: returns the same count as the resolved id set, via a count query")
    void criteria_countMatchesResolvedSet() {
        machine("m-win1", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-win2", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-mac", TENANT_A, "org-1", DeviceType.LAPTOP, OsType.MAC_OS);   // excluded by platform scope

        ScheduleScript schedule = criteria(List.of(WINDOWS), ScheduleDeviceCriteria.builder().build());

        assertThat(resolver.countCriteriaMachines(schedule)).isEqualTo(2L);
        assertThat(resolver.resolveTargetMachineIds(schedule)).hasSize(2);   // count agrees with the id set
    }

    @Test
    @DisplayName("SPECIFIC: resolves assigned devices that are still managed in the schedule's tenant")
    void specific_resolvesAssignedManagedDevicesInTenant() {
        machine("m-1", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-2", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-3", TENANT_B, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-4", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        machine("m-9", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);
        assignedRepository.save(pair("m-1"));
        assignedRepository.save(pair("m-2"));
        assignedRepository.save(pair("m-3"));
        assignedRepository.save(pair("missing-machine"));
        // a join row for a different schedule / tenant must not leak in
        assignedRepository.save(ScheduleScriptMachineAssigned.builder()
                .tenantId(TENANT_A).scriptScheduleId("other-sch").machineId("m-9").build());
        assignedRepository.save(ScheduleScriptMachineAssigned.builder()
                .tenantId(TENANT_B).scriptScheduleId("sch-1").machineId("m-4").build());

        ScheduleScript schedule = ScheduleScript.builder()
                .id("sch-1").tenantId(TENANT_A)
                .selectionMode(ScheduleDeviceSelectionMode.SPECIFIC).build();

        assertThat(resolver.resolveTargetMachineIds(schedule)).containsExactlyInAnyOrder("m-1", "m-2");
    }

    @Test
    @DisplayName("resolveTargetMachineIds returns the machineId value, not the Mongo _id")
    void criteria_returnsMachineIdNotObjectId() {
        machine("device-serial-123", TENANT_A, "org-1", DeviceType.LAPTOP, WINDOWS);

        ScheduleScript schedule = criteria(List.of(WINDOWS), ScheduleDeviceCriteria.builder().build());

        List<String> ids = resolver.resolveTargetMachineIds(schedule);
        assertThat(ids).containsExactly("device-serial-123");
        // sanity: the stored _id is a different (ObjectId) value
        Machine stored = machineRepository.findByMachineId("device-serial-123").orElseThrow();
        assertThat(stored.getId()).isNotEqualTo("device-serial-123");
    }

    private void machine(String machineId, String tenantId, String orgId, DeviceType type, OsType osType) {
        Machine m = new Machine();
        m.setMachineId(machineId);
        m.setTenantId(tenantId);
        m.setOrganizationId(orgId);
        m.setType(type);
        m.setOsType(osType);
        m.setStatus(DeviceStatus.ONLINE);
        machineRepository.save(m);
    }

    private static ScheduleScript criteria(List<OsType> supportedPlatforms, ScheduleDeviceCriteria criteria) {
        return ScheduleScript.builder()
                .id("sch-1").tenantId(TENANT_A)
                .supportedPlatforms(supportedPlatforms)
                .selectionMode(ScheduleDeviceSelectionMode.CRITERIA)
                .deviceCriteria(criteria)
                .build();
    }

    private static ScheduleScriptMachineAssigned pair(String machineId) {
        return ScheduleScriptMachineAssigned.builder()
                .tenantId(TENANT_A).scriptScheduleId("sch-1").machineId(machineId).build();
    }
}
