package com.openframe.data.integration.repository.mdm;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.openframe.data.document.mdm.MdmDeviceEventEntry;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.mdm.MdmDeviceEventRepository;
import com.openframe.data.service.mdm.MdmDeviceEventRecorder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.core.convert.DefaultDbRefResolver;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class MdmDeviceEventRepositoryIT extends BaseMongoIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final String MACHINE_ID = "machine-1";
    private static final Instant AT = Instant.parse("2026-12-15T10:00:00Z");
    private static final Pageable NEWEST_FIRST = PageRequest.of(0, 10,
            Sort.by(Sort.Order.desc("at"), Sort.Order.desc("id")));

    private static MongoClient client;
    private static MongoTemplate rawTemplate;
    private static MdmDeviceEventRepository repository;
    private static MdmDeviceEventRecorder recorder;

    @BeforeAll
    static void setUp() {
        String uri = System.getProperty("mongo.external.uri");
        if (uri == null) {
            if (!MONGO.isRunning()) {
                MONGO.start();
            }
            uri = MONGO.getConnectionString() + "/?directConnection=true";
        }
        client = MongoClients.create(uri);
        MongoDatabaseFactory factory = new SimpleMongoClientDatabaseFactory(client, "test");
        MongoCustomConversions conversions = new MongoCustomConversions(List.of());
        MongoMappingContext mappingContext = new MongoMappingContext();
        mappingContext.setSimpleTypeHolder(conversions.getSimpleTypeHolder());
        mappingContext.afterPropertiesSet();
        MappingMongoConverter converter = new MappingMongoConverter(new DefaultDbRefResolver(factory), mappingContext);
        converter.setCustomConversions(conversions);
        converter.afterPropertiesSet();
        rawTemplate = new MongoTemplate(factory, converter);
        TenantAwareMongoTemplate tenantA = new TenantAwareMongoTemplate(factory, converter, () -> TENANT_A);
        repository = new MongoRepositoryFactory(tenantA).getRepository(MdmDeviceEventRepository.class);
        recorder = new MdmDeviceEventRecorder(rawTemplate);
    }

    @AfterAll
    static void tearDown() {
        client.close();
    }

    @BeforeEach
    void resetCollection() {
        rawTemplate.remove(new Query(), MdmDeviceEventEntry.class);
        rawTemplate.insert(event(TENANT_A, "a-1", AT));
        rawTemplate.insert(event(TENANT_A, "a-2", AT.plusSeconds(60)));
        rawTemplate.insert(event(TENANT_A, "a-3", AT.plusSeconds(60)));
        rawTemplate.insert(event(TENANT_B, "b-1", AT.plusSeconds(30)));
    }

    @Test
    void findByMachineId_eventsOfTwoTenants_givesTheTenantsNewestFirst() {
        // execution
        List<MdmDeviceEventEntry> events = repository.findByMachineId(MACHINE_ID, NEWEST_FIRST);

        // verifications
        assertThat(events).extracting(MdmDeviceEventEntry::getId).containsExactly("a-3", "a-2", "a-1");
    }

    @Test
    void findByMachineIdBefore_cursorAtASharedTime_givesTheRestOfTheTenantsEvents() {
        // execution
        List<MdmDeviceEventEntry> events = repository.findByMachineIdBefore(MACHINE_ID, AT.plusSeconds(60), "a-3",
                NEWEST_FIRST);

        // verifications
        assertThat(events).extracting(MdmDeviceEventEntry::getId).containsExactly("a-2", "a-1");
    }

    @Test
    void findByIdAndMachineId_eventOfAnotherTenant_isNotFound() {
        // execution / verifications
        assertThat(repository.findByIdAndMachineId("b-1", MACHINE_ID)).isEmpty();
        assertThat(repository.findByIdAndMachineId("a-1", MACHINE_ID)).isPresent();
    }

    @Test
    void record_sameStepTwice_keepsOneEvent() {
        // setup
        MdmDeviceEventEntry locked = event(TENANT_A, "lock-1:LOCKED", AT.plusSeconds(120));

        // execution
        recorder.record(locked);
        recorder.record(locked);

        // verifications
        assertThat(rawTemplate.findAll(MdmDeviceEventEntry.class))
                .filteredOn(event -> "lock-1:LOCKED".equals(event.getId()))
                .hasSize(1);
    }

    @Test
    void forget_eventOfAnotherTenant_keepsIt() {
        // execution
        recorder.forget(TENANT_A, "b-1");
        recorder.forget(TENANT_A, "a-1");

        // verifications
        assertThat(rawTemplate.findAll(MdmDeviceEventEntry.class)).extracting(MdmDeviceEventEntry::getId)
                .containsExactlyInAnyOrder("a-2", "a-3", "b-1");
    }

    private static MdmDeviceEventEntry event(String tenantId, String id, Instant at) {
        return MdmDeviceEventEntry.builder()
                .id(id)
                .tenantId(tenantId)
                .machineId(MACHINE_ID)
                .type(MdmDeviceEventType.LOCKED)
                .at(at)
                .build();
    }
}
