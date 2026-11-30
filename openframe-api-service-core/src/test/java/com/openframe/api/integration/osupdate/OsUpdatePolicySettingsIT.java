package com.openframe.api.integration.osupdate;

import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.openframe.api.integration.BaseMongoIntegrationTest;
import com.openframe.api.integration.support.DeviceOsReadTestApplication;
import graphql.ExecutionResult;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = DeviceOsReadTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "openframe.rmm.os-update.enabled=true",
                "openframe.tenant-isolation.enabled=true"
        })
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class OsUpdatePolicySettingsIT extends BaseMongoIntegrationTest {

    private static final String POLICIES = "os_update_policies";

    private static final String CREATE = """
            mutation($input: OsUpdatePolicyInput!) {
              createOsUpdatePolicy(input: $input) { id name machineIds }
            }
            """;
    private static final String READ = """
            query($id: ID!) {
              osUpdatePolicy(id: $id) { name machineIds }
            }
            """;

    @Autowired
    private DgsQueryExecutor queryExecutor;

    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void removeThePolicies() {
        mongoTemplate.getCollection(POLICIES).deleteMany(new Document());
    }

    @Test
    void policyCreatedWithItsDevices_readBackAsItWasSaved() {
        // setup
        Map<String, Object> input = Map.of("name", "Servers", "machineIds", List.of("machine-1", "machine-2"));

        // execution
        ExecutionResult created = queryExecutor.execute(CREATE, Map.of("input", input));

        // verifications
        assertThat(created.getErrors()).isEmpty();
        Map<String, Object> createdPolicy = created.<Map<String, Map<String, Object>>>getData()
                .get("createOsUpdatePolicy");
        assertThat(createdPolicy).containsAllEntriesOf(input);
        ExecutionResult read = queryExecutor.execute(READ, Map.of("id", createdPolicy.get("id")));
        assertThat(read.getErrors()).isEmpty();
        assertThat(read.<Map<String, Map<String, Object>>>getData().get("osUpdatePolicy"))
                .containsAllEntriesOf(input);
    }
}
