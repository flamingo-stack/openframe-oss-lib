package com.openframe.data.repository.delivery;

import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.mongodb.client.MongoCollection;
import org.bson.Document;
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
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

// the sweep's two reads on a real Mongo: the distinct runs outside find(), so its tenant scoping is checked here
@SpringBootTest(classes = MachineDeliveryRepositoryIT.TestApplication.class,
        properties = "openframe.tenant-isolation.enabled=true")
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class MachineDeliveryRepositoryIT extends BaseMongoIntegrationTest {

    private static final String POD_TENANT = "tenant-1";
    private static final String OTHER_TENANT = "tenant-2";
    private static final String MACHINE_ID = "mach-42";
    private static final String OTHER_MACHINE_ID = "mach-43";
    private static final String THIRD_MACHINE_ID = "mach-44";
    private static final String TARGET_ID = "fleetmdm-agent";
    private static final int ONE_ATTEMPT = 1;
    private static final int TWO_ROWS = 2;
    private static final Instant DISPATCHED_AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant DUE_FIRST = Instant.parse("2026-01-01T00:00:30Z");
    private static final Instant DUE_SECOND = Instant.parse("2026-01-01T01:00:00Z");
    private static final Instant DUE_THIRD = Instant.parse("2026-01-01T02:00:00Z");
    private static final Instant NOW = Instant.parse("2026-01-01T06:00:00Z");
    private static final Instant NOT_YET = Instant.parse("2026-01-02T00:00:00Z");

    @Autowired private MachineDeliveryRepository repository;
    @Autowired private TenantAwareMongoTemplate mongoTemplate;

    // the scoped remove leaves the other tenant's rows behind, and their ids collide with the next test's rows
    @BeforeEach
    void setUp() {
        String collectionName = mongoTemplate.getCollectionName(MachineDelivery.class);
        MongoCollection<Document> collection = mongoTemplate.getCollection(collectionName);
        collection.deleteMany(new Document());
    }

    @Test
    void findDueMachineIds_dueRowsOfTwoTenants_onlyThePodTenantsMachines() {
        // setup
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, DUE_FIRST));
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_UPDATE, MACHINE_ID, DeliveryStatus.PENDING, DUE_SECOND));
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, OTHER_MACHINE_ID, DeliveryStatus.PENDING, DUE_FIRST));
        mongoTemplate.insert(row(OTHER_TENANT, DeliveryType.TOOL_INSTALLATION, THIRD_MACHINE_ID, DeliveryStatus.PENDING, DUE_FIRST));

        // execution
        Set<String> machineIds = repository.findDueMachineIds(DeliveryStatus.PENDING, NOW);

        // verifications
        assertThat(machineIds).containsExactlyInAnyOrder(MACHINE_ID, OTHER_MACHINE_ID);
    }

    @Test
    void findDueMachineIds_rowNotYetDue_leftOut() {
        // setup
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, NOT_YET));

        // execution
        Set<String> machineIds = repository.findDueMachineIds(DeliveryStatus.PENDING, NOW);

        // verifications
        assertThat(machineIds).isEmpty();
    }

    @Test
    void findDueMachineIds_rowOfAnotherStatus_leftOut() {
        // setup
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.ACKED, DUE_FIRST));

        // execution
        Set<String> machineIds = repository.findDueMachineIds(DeliveryStatus.PENDING, NOW);

        // verifications
        assertThat(machineIds).isEmpty();
    }

    @Test
    void findDueOfMachines_rowsOfThreeMachines_onlyTheNamedOnesOldestFirst() {
        // setup
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, DUE_SECOND));
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, OTHER_MACHINE_ID, DeliveryStatus.PENDING, DUE_FIRST));
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, THIRD_MACHINE_ID, DeliveryStatus.PENDING, DUE_FIRST));

        // execution
        List<MachineDelivery> due = repository.findDueOfMachines(DeliveryStatus.PENDING, Set.of(), List.of(MACHINE_ID, OTHER_MACHINE_ID), NOW);

        // verifications
        assertThat(due).extracting(MachineDelivery::getMachineId).containsExactly(OTHER_MACHINE_ID, MACHINE_ID);
    }

    @Test
    void findDueOfMachines_exceptedType_leftOut() {
        // setup
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, DUE_FIRST));
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.REMOTE_ACCESS_REQUEST, MACHINE_ID, DeliveryStatus.PENDING, DUE_FIRST));

        // execution
        List<MachineDelivery> due = repository.findDueOfMachines(DeliveryStatus.PENDING, Set.of(DeliveryType.REMOTE_ACCESS_REQUEST), List.of(MACHINE_ID), NOW);

        // verifications
        assertThat(due).extracting(MachineDelivery::getType).containsExactly(DeliveryType.TOOL_INSTALLATION);
    }

    @Test
    void findDueOfMachines_otherTenantsRowOfTheSameMachine_leftOut() {
        // setup
        mongoTemplate.insert(row(OTHER_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, DUE_FIRST));

        // execution
        List<MachineDelivery> due = repository.findDueOfMachines(DeliveryStatus.PENDING, Set.of(), List.of(MACHINE_ID), NOW);

        // verifications
        assertThat(due).isEmpty();
    }

    @Test
    void findDueOfMachines_limitBelowTheDueRows_oldestOnes() {
        // setup
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, MACHINE_ID, DeliveryStatus.PENDING, DUE_THIRD));
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, OTHER_MACHINE_ID, DeliveryStatus.PENDING, DUE_FIRST));
        mongoTemplate.insert(row(POD_TENANT, DeliveryType.TOOL_INSTALLATION, THIRD_MACHINE_ID, DeliveryStatus.PENDING, DUE_SECOND));
        List<String> machineIds = List.of(MACHINE_ID, OTHER_MACHINE_ID, THIRD_MACHINE_ID);

        // execution
        List<MachineDelivery> due = repository.findDueOfMachines(DeliveryStatus.PENDING, Set.of(), machineIds, NOW, TWO_ROWS);

        // verifications
        assertThat(due).extracting(MachineDelivery::getMachineId).containsExactly(OTHER_MACHINE_ID, THIRD_MACHINE_ID);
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
