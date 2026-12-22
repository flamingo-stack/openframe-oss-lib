package com.openframe.data.repository.rmm.software;

import com.openframe.data.document.rmm.software.DeviceSoftware;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.RmmIntegrationTestApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = RmmIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class CustomDeviceSoftwareRepositoryImplIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "tenant-1";
    private static final String OTHER_TENANT = "tenant-2";
    private static final long CHROME = 42L;
    private static final long SLACK = 43L;

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private DeviceSoftwareRepository repository;

    @BeforeEach
    void clean() {
        mongoTemplate.dropCollection(DeviceSoftware.class);
        MongoMappingContext mappingContext = (MongoMappingContext) mongoTemplate.getConverter().getMappingContext();
        IndexOperations indexOps = mongoTemplate.indexOps(DeviceSoftware.class);
        new MongoPersistentEntityIndexResolver(mappingContext).resolveIndexFor(DeviceSoftware.class)
                .forEach(indexOps::createIndex);
    }

    @Test
    void upsertByTitle_newTitles_insertsARowEach() {
        repository.upsertByTitle(List.of(row(TENANT, "m1", CHROME, "131.0"), row(TENANT, "m1", SLACK, "4.0")));

        assertThat(repository.findByTenantIdAndMachineId(TENANT, "m1"))
                .extracting(DeviceSoftware::getSoftwareTitleId).containsExactlyInAnyOrder(CHROME, SLACK);
    }

    @Test
    void upsertByTitle_secondPodWritesATitleTheFirstPodJustWrote_keepsOneRow() {
        repository.upsertByTitle(List.of(row(TENANT, "m1", CHROME, "131.0"), row(TENANT, "m1", SLACK, "4.0")));

        repository.upsertByTitle(List.of(row(TENANT, "m1", CHROME, "131.0"), row(TENANT, "m1", SLACK, "4.0")));

        assertThat(repository.findByTenantIdAndMachineId(TENANT, "m1"))
                .extracting(DeviceSoftware::getSoftwareTitleId).containsExactlyInAnyOrder(CHROME, SLACK);
    }

    @Test
    void upsertByTitle_twoPodsWriteTheSameTitlesAtOnce_keepOneRowPerTitle() throws Exception {
        List<DeviceSoftware> titles = LongStream.rangeClosed(1, 50)
                .mapToObj(titleId -> row(TENANT, "m1", titleId, "1.0"))
                .toList();
        CyclicBarrier start = new CyclicBarrier(2);
        Callable<Void> pod = () -> {
            start.await();
            repository.upsertByTitle(titles);
            return null;
        };
        ExecutorService pods = Executors.newFixedThreadPool(2);
        try {
            List<Future<Void>> writes = pods.invokeAll(List.of(pod, pod));
            for (Future<Void> write : writes) {
                write.get();
            }
        } finally {
            pods.shutdownNow();
        }

        assertThat(repository.findByTenantIdAndMachineId(TENANT, "m1")).hasSize(50)
                .extracting(DeviceSoftware::getSoftwareTitleId).doesNotHaveDuplicates();
    }

    @Test
    void upsertByTitle_titleTheMachineHas_replacesTheRowAndKeepsItsId() {
        repository.upsertByTitle(List.of(row(TENANT, "m1", CHROME, "131.0")));
        String rowId = repository.findByTenantIdAndMachineId(TENANT, "m1").getFirst().getId();

        repository.upsertByTitle(List.of(row(TENANT, "m1", CHROME, "132.0")));

        assertThat(repository.findByTenantIdAndMachineId(TENANT, "m1")).singleElement().satisfies(row -> {
            assertThat(row.getId()).isEqualTo(rowId);
            assertThat(row.getVersions()).containsExactly("132.0");
        });
    }

    @Test
    void upsertByTitle_rowWithAnotherId_stillMatchesByTitle() {
        repository.upsertByTitle(List.of(row(TENANT, "m1", CHROME, "131.0")));
        DeviceSoftware stale = row(TENANT, "m1", CHROME, "132.0");
        stale.setId("not-the-stored-id");

        repository.upsertByTitle(List.of(stale));

        assertThat(repository.findByTenantIdAndMachineId(TENANT, "m1")).singleElement()
                .extracting(DeviceSoftware::getVersions).asList().containsExactly("132.0");
    }

    @Test
    void upsertByTitle_sameTitleOnAnotherMachineOrTenant_isLeftAlone() {
        repository.upsertByTitle(List.of(row(TENANT, "m2", CHROME, "120.0"), row(OTHER_TENANT, "m1", CHROME, "100.0")));

        repository.upsertByTitle(List.of(row(TENANT, "m1", CHROME, "131.0")));

        assertThat(repository.findByTenantIdAndMachineId(TENANT, "m2")).singleElement()
                .extracting(DeviceSoftware::getVersions).asList().containsExactly("120.0");
        assertThat(repository.findByTenantIdAndMachineId(OTHER_TENANT, "m1")).singleElement()
                .extracting(DeviceSoftware::getVersions).asList().containsExactly("100.0");
    }

    @Test
    void upsertByTitle_noRows_writesNothing() {
        repository.upsertByTitle(List.of());

        assertThat(mongoTemplate.count(new Query(), DeviceSoftware.class))
                .isZero();
    }

    private static DeviceSoftware row(String tenantId, String machineId, long titleId, String version) {
        return DeviceSoftware.builder()
                .tenantId(tenantId)
                .machineId(machineId)
                .softwareTitleId(titleId)
                .name("App " + titleId)
                .versions(List.of(version))
                .vulnerabilities(List.of())
                .machineConnected(true)
                .build();
    }
}
