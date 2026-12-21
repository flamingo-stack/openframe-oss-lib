package com.openframe.stream.handler.software;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.openframe.data.document.rmm.software.DeviceSoftware;
import com.openframe.data.repository.rmm.software.CustomDeviceSoftwareRepositoryImpl;
import com.openframe.data.repository.rmm.software.DeviceSoftwareRepository;
import com.openframe.data.service.rmm.software.SoftwareProjectionTrigger;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.sdk.fleetmdm.model.HostSoftwareInstalledVersion;
import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;
import com.openframe.stream.handler.software.FleetHostResolver.FleetHostRef;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.data.repository.core.support.RepositoryComposition.RepositoryFragments;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class DeviceSoftwareHandlerIT {

    private static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7"));
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String TENANT = "t1";
    private static final String MACHINE = "m1";
    private static final long HOST = 4644L;
    private static final long OTHER_HOST = 4645L;
    private static final long CHROME = 101L;

    private static MongoClient client;
    private static MongoTemplate mongoTemplate;
    private static DeviceSoftwareRepository realRepository;

    private FleetHostResolver fleetHostResolver;
    private FleetHostSoftwareCache fleetHostSoftwareCache;
    private DeviceSoftwareRepository repository;
    private DeviceSoftwareHandler handler;

    @BeforeAll
    static void startMongo() {
        MONGO.start();
        client = MongoClients.create(MONGO.getConnectionString());
        mongoTemplate = new MongoTemplate(client, "software_it");
        realRepository = new MongoRepositoryFactory(mongoTemplate).getRepository(DeviceSoftwareRepository.class,
                RepositoryFragments.just(new CustomDeviceSoftwareRepositoryImpl(mongoTemplate)));
    }

    @AfterAll
    static void stopMongo() {
        client.close();
        MONGO.stop();
    }

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(DeviceSoftware.class);
        createAnnotatedIndexes();
        fleetHostResolver = mock(FleetHostResolver.class);
        fleetHostSoftwareCache = mock(FleetHostSoftwareCache.class);
        MachineFleetMembership membership = mock(MachineFleetMembership.class);
        when(membership.isInFleet(any())).thenReturn(true);
        repository = mock(DeviceSoftwareRepository.class, delegatesTo(realRepository));
        handler = new DeviceSoftwareHandler(fleetHostResolver, membership, fleetHostSoftwareCache, repository,
                mock(SoftwareProjectionTrigger.class), Set.of());
        hostOfMachine(HOST);
        hostOfMachine(OTHER_HOST);
    }

    @Test
    void sameTitleTwiceInOneFleetAnswer_keepsOneRowForTheTitle() {
        softwareOf(HOST, title(CHROME, "Google Chrome", "131.0"), title(CHROME, "Google Chrome", "132.0"));

        handler.handle(insert(HOST), null);

        assertThat(rows()).extracting(DeviceSoftware::getSoftwareTitleId).containsExactly(CHROME);
    }

    @Test
    void twoFleetHostsOfOneMachineWriteTheSameTitleAtOnce_keepsOneRowForTheTitle() {
        softwareOf(HOST, title(CHROME, "Google Chrome", "131.0"));
        softwareOf(OTHER_HOST, title(CHROME, "Google Chrome", "131.0"));
        AtomicBoolean otherHostRan = new AtomicBoolean();
        doAnswer(invocation -> {
            List<DeviceSoftware> existing = realRepository.findByTenantIdAndMachineId(TENANT, MACHINE);
            if (otherHostRan.compareAndSet(false, true)) {
                handler.handle(insert(OTHER_HOST), null);
            }
            return existing;
        }).when(repository).findByTenantIdAndMachineId(TENANT, MACHINE);

        handler.handle(insert(HOST), null);

        assertThat(rows()).extracting(DeviceSoftware::getSoftwareTitleId).containsExactly(CHROME);
    }

    @Test
    void sameTitleTwiceInOneFleetAnswer_keepsTheVersionsOfBoth() {
        softwareOf(HOST, title(CHROME, "Google Chrome", "131.0"), title(CHROME, "Google Chrome", "132.0"));

        handler.handle(insert(HOST), null);

        assertThat(rows()).singleElement().extracting(DeviceSoftware::getVersions).asList()
                .containsExactlyInAnyOrder("131.0", "132.0");
    }

    @Test
    void newVersionOfAnInstalledTitle_updatesTheRowInPlace() {
        softwareOf(HOST, title(CHROME, "Google Chrome", "131.0"));
        handler.handle(insertAt(HOST, 1), null);
        String rowId = rows().getFirst().getId();
        softwareOf(HOST, title(CHROME, "Google Chrome", "132.0"));

        handler.handle(insertAt(HOST, 2), null);

        assertThat(rows()).singleElement().satisfies(row -> {
            assertThat(row.getId()).isEqualTo(rowId);
            assertThat(row.getVersions()).containsExactly("132.0");
        });
    }

    private void createAnnotatedIndexes() {
        MongoMappingContext mappingContext = (MongoMappingContext) mongoTemplate.getConverter().getMappingContext();
        IndexOperations indexOps = mongoTemplate.indexOps(DeviceSoftware.class);
        new MongoPersistentEntityIndexResolver(mappingContext).resolveIndexFor(DeviceSoftware.class)
                .forEach(indexOps::createIndex);
    }

    private void hostOfMachine(long hostId) {
        String fleetHostId = String.valueOf(hostId);
        when(fleetHostResolver.isResolvable(fleetHostId)).thenReturn(true);
        when(fleetHostResolver.resolve(fleetHostId)).thenReturn(new FleetHostRef(TENANT, MACHINE));
    }

    private void softwareOf(long hostId, HostSoftwareTitle... titles) {
        when(fleetHostSoftwareCache.hostSoftware(eq(TENANT), eq(hostId), anyString())).thenReturn(Arrays.asList(titles));
    }

    private List<DeviceSoftware> rows() {
        return realRepository.findByTenantIdAndMachineId(TENANT, MACHINE);
    }

    private static DeserializedDebeziumMessage insert(long hostId) {
        return insertAt(hostId, hostId);
    }

    private static DeserializedDebeziumMessage insertAt(long hostId, long transaction) {
        ObjectNode row = MAPPER.createObjectNode().put("host_id", hostId).put("software_id", 7);
        DebeziumMessage.Payload<tools.jackson.databind.JsonNode> payload = new DebeziumMessage.Payload<>();
        payload.setOperation("c");
        payload.setAfter(row);
        DebeziumMessage.Payload.Source source = new DebeziumMessage.Payload.Source();
        source.setGtid("3e11fa47-71ca-11e1-9e33-c80aa9429562:" + transaction);
        payload.setSource(source);
        DeserializedDebeziumMessage message = new DeserializedDebeziumMessage();
        message.setPayload(payload);
        return message;
    }

    private static HostSoftwareTitle title(long id, String name, String version) {
        HostSoftwareInstalledVersion installed = new HostSoftwareInstalledVersion();
        installed.setVersion(version);
        HostSoftwareTitle title = new HostSoftwareTitle();
        title.setId(id);
        title.setName(name);
        title.setSource("programs");
        title.setInstalledVersions(List.of(installed));
        return title;
    }
}
