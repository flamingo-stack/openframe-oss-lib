package com.openframe.data.integration.document.rmm;

import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.RmmIntegrationTestApplication;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = RmmIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class OsUpdatePolicyIndexesIT extends BaseMongoIntegrationTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String OTHER_TENANT_ID = "tenant-2";
    private static final String UNIQUE_INDEX = "tenant_machine";

    @Autowired private MongoTemplate mongoTemplate;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(OsUpdatePolicy.class);
    }

    @Test
    void ensureIndexes_policiesOfTheOldShapeStored_indexCreatedAndUnique() {
        // setup
        String collection = mongoTemplate.getCollectionName(OsUpdatePolicy.class);
        Document firstOldPolicy = oldShapePolicy("Laptops", "machine-1");
        Document secondOldPolicy = oldShapePolicy("Kiosks", "machine-1");
        mongoTemplate.insert(firstOldPolicy, collection);
        mongoTemplate.insert(secondOldPolicy, collection);

        // execution
        assertThatCode(this::ensureIndexes).doesNotThrowAnyException();

        // verifications
        assertThat(uniqueIndex().isUnique()).isTrue();
        assertThat(mongoTemplate.getCollection(collection).countDocuments()).isEqualTo(2);
    }

    @Test
    void insert_deviceNamedByAnotherPolicyOfTheTenant_refused() {
        // setup
        ensureIndexes();
        OsUpdatePolicy laptopsPolicy = policy(TENANT_ID, "Laptops", List.of("machine-1", "machine-2"));
        OsUpdatePolicy kiosksPolicy = policy(TENANT_ID, "Kiosks", List.of("machine-2", "machine-3"));
        mongoTemplate.insert(laptopsPolicy);

        // execution, verifications
        assertThatThrownBy(() -> mongoTemplate.insert(kiosksPolicy)).isInstanceOf(DuplicateKeyException.class);
        assertThat(mongoTemplate.findAll(OsUpdatePolicy.class)).extracting(OsUpdatePolicy::getName)
                .containsExactly("Laptops");
    }

    @Test
    void save_storedPolicyTakesADeviceOfAnotherPolicy_refused() {
        // setup
        ensureIndexes();
        OsUpdatePolicy laptopsPolicy = policy(TENANT_ID, "Laptops", List.of("machine-1"));
        OsUpdatePolicy kiosksPolicy = policy(TENANT_ID, "Kiosks", List.of("machine-2"));
        mongoTemplate.insert(laptopsPolicy);
        OsUpdatePolicy storedKiosksPolicy = mongoTemplate.insert(kiosksPolicy);
        storedKiosksPolicy.setMachineIds(List.of("machine-2", "machine-1"));

        // execution, verifications
        assertThatThrownBy(() -> mongoTemplate.save(storedKiosksPolicy)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void insert_sameDeviceIdInAnotherTenant_saved() {
        // setup
        ensureIndexes();
        OsUpdatePolicy laptopsPolicy = policy(TENANT_ID, "Laptops", List.of("machine-1"));
        OsUpdatePolicy otherTenantPolicy = policy(OTHER_TENANT_ID, "Laptops", List.of("machine-1"));
        mongoTemplate.insert(laptopsPolicy);

        // execution, verifications
        assertThatCode(() -> mongoTemplate.insert(otherTenantPolicy)).doesNotThrowAnyException();
    }

    @Test
    void insert_twoPoliciesThatNameNoDevice_bothSaved() {
        // setup
        ensureIndexes();
        OsUpdatePolicy emptyPolicy = policy(TENANT_ID, "Empty", List.of());
        OsUpdatePolicy otherEmptyPolicy = policy(TENANT_ID, "Other empty", List.of());
        OsUpdatePolicy policyWithoutList = policy(TENANT_ID, "No list", null);
        OsUpdatePolicy otherPolicyWithoutList = policy(TENANT_ID, "Other no list", null);

        // execution
        mongoTemplate.insert(emptyPolicy);
        mongoTemplate.insert(otherEmptyPolicy);
        mongoTemplate.insert(policyWithoutList);
        mongoTemplate.insert(otherPolicyWithoutList);

        // verifications
        assertThat(mongoTemplate.findAll(OsUpdatePolicy.class)).hasSize(4);
    }

    private void ensureIndexes() {
        IndexOperations indexOperations = mongoTemplate.indexOps(OsUpdatePolicy.class);
        new MongoPersistentEntityIndexResolver(mongoTemplate.getConverter().getMappingContext())
                .resolveIndexFor(OsUpdatePolicy.class)
                .forEach(indexOperations::ensureIndex);
    }

    private IndexInfo uniqueIndex() {
        return mongoTemplate.indexOps(OsUpdatePolicy.class).getIndexInfo().stream()
                .filter(indexInfo -> UNIQUE_INDEX.equals(indexInfo.getName()))
                .findFirst().orElseThrow();
    }

    // The policy as it was stored before the device list moved to the top level.
    private static Document oldShapePolicy(String name, String machineId) {
        Document target = new Document("type", "DEVICE").append("machineIds", List.of(machineId));
        return new Document("tenantId", TENANT_ID).append("name", name).append("target", target);
    }

    private static OsUpdatePolicy policy(String tenantId, String name, List<String> machineIds) {
        return OsUpdatePolicy.builder().tenantId(tenantId).name(name).machineIds(machineIds).build();
    }
}
