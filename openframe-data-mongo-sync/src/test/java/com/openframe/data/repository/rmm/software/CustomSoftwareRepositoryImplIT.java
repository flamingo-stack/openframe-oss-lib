package com.openframe.data.repository.rmm.software;

import com.openframe.data.document.rmm.software.Software;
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

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = RmmIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class CustomSoftwareRepositoryImplIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "tenant-1";
    private static final String OTHER_TENANT = "tenant-2";
    private static final long CHROME = 42L;
    private static final int TITLES = 50;

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private SoftwareRepository repository;

    @BeforeEach
    void clean() {
        mongoTemplate.dropCollection(Software.class);
        MongoMappingContext mappingContext = (MongoMappingContext) mongoTemplate.getConverter().getMappingContext();
        IndexOperations indexOps = mongoTemplate.indexOps(Software.class);
        new MongoPersistentEntityIndexResolver(mappingContext).resolveIndexFor(Software.class)
                .forEach(indexOps::createIndex);
    }

    @Test
    void upsertByTitle_newTitle_insertsIt() {
        repository.upsertByTitle(software(TENANT, CHROME, 3));

        assertThat(repository.findByTenantIdAndSoftwareTitleId(TENANT, CHROME)).get()
                .extracting(Software::getDevicesCount).isEqualTo(3);
    }

    @Test
    void upsertByTitle_twoPodsProjectTheSameNewTitlesAtOnce_keepOneDocumentPerTitle() throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        Callable<Void> pod = () -> {
            start.await();
            for (long titleId = 1; titleId <= TITLES; titleId++) {
                repository.upsertByTitle(software(TENANT, titleId, 1));
            }
            return null;
        };
        ExecutorService pods = Executors.newFixedThreadPool(2);
        try {
            List<Future<Void>> projections = pods.invokeAll(List.of(pod, pod));
            for (Future<Void> projection : projections) {
                projection.get();
            }
        } finally {
            pods.shutdownNow();
        }

        assertThat(mongoTemplate.findAll(Software.class)).hasSize(TITLES)
                .extracting(Software::getSoftwareTitleId).doesNotHaveDuplicates();
    }

    @Test
    void upsertByTitle_titleTheTenantHas_replacesItAndKeepsItsId() {
        repository.upsertByTitle(software(TENANT, CHROME, 3));
        Software stored = repository.findByTenantIdAndSoftwareTitleId(TENANT, CHROME).orElseThrow();
        stored.setDevicesCount(5);

        repository.upsertByTitle(stored);

        assertThat(mongoTemplate.findAll(Software.class)).singleElement().satisfies(software -> {
            assertThat(software.getId()).isEqualTo(stored.getId());
            assertThat(software.getDevicesCount()).isEqualTo(5);
        });
    }

    @Test
    void upsertByTitle_titleAnotherPodJustInserted_replacesItInsteadOfAddingOne() {
        repository.upsertByTitle(software(TENANT, CHROME, 3));

        repository.upsertByTitle(software(TENANT, CHROME, 4));

        assertThat(mongoTemplate.findAll(Software.class)).singleElement()
                .extracting(Software::getDevicesCount).isEqualTo(4);
    }

    @Test
    void upsertByTitle_sameTitleOfAnotherTenant_isLeftAlone() {
        repository.upsertByTitle(software(OTHER_TENANT, CHROME, 7));

        repository.upsertByTitle(software(TENANT, CHROME, 3));

        assertThat(repository.findByTenantIdAndSoftwareTitleId(OTHER_TENANT, CHROME)).get()
                .extracting(Software::getDevicesCount).isEqualTo(7);
        assertThat(mongoTemplate.count(new Query(), Software.class)).isEqualTo(2);
    }

    private static Software software(String tenantId, long titleId, int devices) {
        return Software.builder()
                .tenantId(tenantId)
                .softwareTitleId(titleId)
                .name("App " + titleId)
                .nameLower("app " + titleId)
                .devicesCount(devices)
                .build();
    }
}
