package com.openframe.data.repository.delivery;

import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration;
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Primary;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// the wake reads a machine's open rows through the derived finder and moves them under a guard: both on a real Mongo
@SpringBootTest(classes = MachineDeliveryRepositoryIT.TestApplication.class,
        properties = "openframe.tenant-isolation.enabled=true")
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class MachineDeliveryRepositoryIT extends BaseMongoIntegrationTest {

    private static final String POD_TENANT = "tenant-1";
    private static final String OTHER_TENANT = "tenant-2";
    private static final String MACHINE_ID = "mach-42";
    private static final String OTHER_MACHINE_ID = "mach-43";
    private static final String TARGET_ID = "fleetmdm-agent";
    private static final String MACHINE_INDEX = "machine_delivery_machine";
    private static final int ONE_ATTEMPT = 1;
    private static final int TWO_ATTEMPTS = 2;
    private static final Instant DISPATCHED_AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant DUE_AT = Instant.parse("2026-01-01T00:00:30Z");
    private static final Instant NOW = Instant.parse("2026-01-01T06:00:00Z");
    private static final Instant PARKED_UNTIL = Instant.parse("2026-01-02T00:00:00Z");

    @Autowired private MachineDeliveryRepository repository;
    @Autowired private TenantAwareMongoTemplate mongoTemplate;

    @BeforeEach
    void setUp() {
        mongoTemplate.remove(new Query(), MachineDelivery.class);
    }

    @Test
    void findByMachineIdAndStatus_pendingRowsOfTheMachine_onlyThoseOfThePodTenant() {
        // setup
        MachineDelivery parked = mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, PARKED_UNTIL));
        MachineDelivery due = mongoTemplate.insert(row(POD_TENANT, DeliveryType.CLIENT_UPDATE, MACHINE_ID, DeliveryStatus.PENDING, DUE_AT));
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_UPDATE, MACHINE_ID, DeliveryStatus.DONE, DUE_AT));
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, OTHER_MACHINE_ID, DeliveryStatus.PENDING, PARKED_UNTIL));
        mongoTemplate.insert(row(OTHER_TENANT, DeliveryType.CLIENT_UNINSTALL, MACHINE_ID, DeliveryStatus.PENDING, PARKED_UNTIL));

        // execution
        List<MachineDelivery> found = repository.findByMachineIdAndStatus(MACHINE_ID, DeliveryStatus.PENDING);

        // verifications
        assertThat(found)
                .extracting(MachineDelivery::getId)
                .containsExactlyInAnyOrder(parked.getId(), due.getId());
    }

    @Test
    void findByMachineIdAndStatus_machineIndex_createdWithTheCollection() {
        // execution
        List<IndexInfo> indexes = mongoTemplate.indexOps(MachineDelivery.class).getIndexInfo();

        // verifications
        assertThat(indexes)
                .extracting(IndexInfo::getName)
                .contains(MACHINE_INDEX);
    }

    @Test
    void postpone_dueAtAsRead_moved() {
        // setup
        MachineDelivery parked = mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, DUE_AT));

        // execution
        boolean moved = repository.postpone(parked.getId(), DeliveryStatus.UNACKED, DISPATCHED_AT, DUE_AT, PARKED_UNTIL);

        // verifications
        assertThat(moved).isTrue();
        assertThat(dueAtOf(parked.getId())).contains(PARKED_UNTIL);
    }

    @Test
    void postpone_dueAtMovedSinceTheRead_leftAsItIs() {
        // setup
        MachineDelivery woken = mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, NOW));

        // execution
        boolean moved = repository.postpone(woken.getId(), DeliveryStatus.UNACKED, DISPATCHED_AT, DUE_AT, PARKED_UNTIL);

        // verifications
        assertThat(moved).isFalse();
        assertThat(dueAtOf(woken.getId())).contains(NOW);
    }

    @Test
    void markDue_attemptAsRead_moved() {
        // setup
        MachineDelivery parked = mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, PARKED_UNTIL));

        // execution
        boolean moved = repository.markDue(parked.getId(), DeliveryStatus.UNACKED, DISPATCHED_AT, ONE_ATTEMPT, NOW);

        // verifications
        assertThat(moved).isTrue();
        assertThat(dueAtOf(parked.getId())).contains(NOW);
    }

    @Test
    void markDue_republishedSinceTheRead_leftAsItIs() {
        // setup
        MachineDelivery republished = row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, PARKED_UNTIL);
        republished.setAttempts(TWO_ATTEMPTS);
        mongoTemplate.insert(republished);

        // execution
        boolean moved = repository.markDue(republished.getId(), DeliveryStatus.UNACKED, DISPATCHED_AT, ONE_ATTEMPT, NOW);

        // verifications
        assertThat(moved).isFalse();
        assertThat(dueAtOf(republished.getId())).contains(PARKED_UNTIL);
    }

    private Optional<Instant> dueAtOf(String id) {
        return repository.findByIdOnPrimary(id).map(MachineDelivery::getDueAt);
    }

    private static MachineDelivery row(String tenantId, DeliveryType type, String machineId, DeliveryStatus status, Instant dueAt) {
        return MachineDelivery.builder()
                .id(type + ":" + TARGET_ID + ":" + machineId)
                .tenantId(tenantId)
                .type(type)
                .targetId(TARGET_ID)
                .machineId(machineId)
                .status(status)
                .attempts(ONE_ATTEMPT)
                .dispatchedAt(DISPATCHED_AT)
                .dueAt(dueAt)
                .build();
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({MongoAutoConfiguration.class, DataMongoAutoConfiguration.class})
    @EnableMongoRepositories(basePackageClasses = MachineDeliveryRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = MachineDeliveryRepository.class))
    static class TestApplication {

        @Bean
        @Primary
        TenantAwareMongoTemplate mongoTemplate(MongoDatabaseFactory mongoDatabaseFactory, MongoConverter mongoConverter) {
            return new TenantAwareMongoTemplate(mongoDatabaseFactory, mongoConverter, () -> POD_TENANT);
        }
    }
}
