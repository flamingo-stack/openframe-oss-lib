package com.openframe.api.integration.osupdate;

import com.mongodb.client.MongoCollection;
import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.openframe.access.SecurityContextCustomerScope;
import com.openframe.access.SecurityContextCustomerScope.MissingCaller;
import com.openframe.api.integration.BaseMongoIntegrationTest;
import com.openframe.api.integration.support.DeviceOsReadTestApplication;
import com.openframe.security.access.BuiltInRole;
import graphql.ExecutionResult;
import graphql.GraphQLError;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.openframe.api.integration.support.DeviceOsReadTestApplication.TENANT_ID;
import static com.openframe.api.security.AccessAuthentications.customers;
import static com.openframe.api.security.AccessAuthentications.enforce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The OS update list and its tenant-wide settings for a person limited to customer A, with the customer filter of
 * {@code openframe.access.mode=enforce}, in a tenant whose customer B has an update A has not.
 */
@SpringBootTest(
        classes = {DeviceOsReadTestApplication.class, OsUpdateCustomerScopeIT.EnforcedCustomerFilter.class},
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "openframe.rmm.os-update.enabled=true",
                "openframe.tenant-isolation.enabled=true"
        })
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class OsUpdateCustomerScopeIT extends BaseMongoIntegrationTest {

    private static final String OWN_MACHINES = "os-update-scope-";
    private static final String MACHINE_OF_A = OWN_MACHINES + "a";
    private static final String MACHINE_OF_B = OWN_MACHINES + "b";
    private static final String ORG_A = "org-a";
    private static final String ORG_B = "org-b";
    private static final String SHARED = "11111111-0000-4444-8888-99aabbccddee:1";
    private static final String ONLY_B = "22222222-0000-4444-8888-99aabbccddee:1";

    private static final String OS_UPDATES = """
            query($filter: OsUpdateFilterInput) {
              osUpdates(filter: $filter) { edges { node { id identifier pendingDeviceCount installedDeviceCount } } }
            }
            """;
    private static final String OS_UPDATE_FILTERS = """
            query($filter: OsUpdateFilterInput) {
              osUpdateFilters(filter: $filter) { classifications { value count } filteredCount }
            }
            """;
    private static final String SKIP = "mutation($id: ID!) { skipOsUpdate(id: $id) { id } }";
    private static final String UNSKIP = "mutation($id: ID!) { unskipOsUpdate(id: $id) { id } }";
    private static final String SAVE_SETTINGS = """
            mutation($input: OsUpdateSettingsInput!) {
              updateOsUpdateSettings(input: $input) { addNewDevicesAutomatically }
            }
            """;

    @Autowired
    private DgsQueryExecutor queryExecutor;

    @Autowired
    private MongoTemplate mongoTemplate;

    private String sharedId;

    /** The customer filter as {@code enforce} wires it; a thread with no caller only logs. */
    @TestConfiguration
    static class EnforcedCustomerFilter {

        @Bean
        SecurityContextCustomerScope securityContextCustomerScope() {
            return new SecurityContextCustomerScope(MissingCaller.LOG);
        }
    }

    @BeforeEach
    void storeAnUpdateOfBothCustomersAndOneOfBOnly() {
        collection("machines").deleteMany(new Document("machineId", new Document("$regex", "^" + OWN_MACHINES)));
        collection("os_update_devices").deleteMany(new Document());
        collection("os_updates").deleteMany(new Document());
        collection("os_update_settings").deleteMany(new Document());

        collection("machines").insertMany(List.of(machine(MACHINE_OF_A, ORG_A), machine(MACHINE_OF_B, ORG_B)));
        Document shared = osUpdate(SHARED);
        collection("os_updates").insertMany(List.of(shared, osUpdate(ONLY_B)));
        sharedId = shared.getObjectId("_id").toHexString();
        collection("os_update_devices").insertMany(List.of(
                osUpdateOnDevice(MACHINE_OF_A, ORG_A, SHARED, "NOT_INSTALLED"),
                osUpdateOnDevice(MACHINE_OF_B, ORG_B, SHARED, "INSTALLED"),
                osUpdateOnDevice(MACHINE_OF_B, ORG_B, ONLY_B, "NOT_INSTALLED")));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void osUpdates_personLimitedToANamingNoCustomer_sameAsNamingA_nothingOnlyBNeeds() {
        // setup
        signIn(limitedToA());

        // execution
        List<Map<String, Object>> namingNone = osUpdates(null);
        List<Map<String, Object>> namingA = osUpdates(Map.of("organizationIds", List.of(ORG_A)));

        // verifications
        assertThat(namingNone)
                .extracting(node -> node.get("identifier"), node -> node.get("pendingDeviceCount"),
                        node -> node.get("installedDeviceCount"))
                .containsExactly(tuple(SHARED, 1, 0));
        assertThat(namingNone).isEqualTo(namingA);
    }

    @Test
    void osUpdateFilters_personLimitedToANamingNoCustomer_sameAsNamingA() {
        // setup
        signIn(limitedToA());

        // execution
        Map<String, Object> namingNone = osUpdateFilters(Map.of());
        Map<String, Object> namingA = osUpdateFilters(Map.of("organizationIds", List.of(ORG_A)));

        // verifications
        assertThat(namingNone.get("filteredCount")).isEqualTo(1);
        assertThat(namingNone).isEqualTo(namingA);
    }

    @Test
    void osUpdatesAndFilters_callerWithEveryCustomer_everyUpdateOfTheTenantAsWithoutAccess() {
        // setup
        List<Map<String, Object>> withoutAccess = osUpdates(null);
        Map<String, Object> filtersWithoutAccess = osUpdateFilters(Map.of());
        signIn(enforce("admin-1", BuiltInRole.ADMIN));

        // execution
        List<Map<String, Object>> everyCustomer = osUpdates(null);
        Map<String, Object> filtersOfEveryCustomer = osUpdateFilters(Map.of());

        // verifications
        assertThat(everyCustomer)
                .extracting(node -> node.get("identifier"), node -> node.get("pendingDeviceCount"),
                        node -> node.get("installedDeviceCount"))
                .containsExactlyInAnyOrder(tuple(SHARED, 1, 1), tuple(ONLY_B, 1, 0));
        assertThat(everyCustomer).isEqualTo(withoutAccess);
        assertThat(filtersOfEveryCustomer.get("filteredCount")).isEqualTo(2);
        assertThat(filtersOfEveryCustomer).isEqualTo(filtersWithoutAccess);
    }

    @Test
    void tenantWideChanges_personLimitedToA_forbiddenNamingNoPermissionAndNothingStored() {
        // setup
        signIn(limitedToA());

        // execution
        ExecutionResult skip = queryExecutor.execute(SKIP, Map.of("id", sharedId));
        ExecutionResult unskip = queryExecutor.execute(UNSKIP, Map.of("id", sharedId));
        ExecutionResult settings = queryExecutor.execute(SAVE_SETTINGS,
                Map.of("input", Map.of("addNewDevicesAutomatically", false)));

        // verifications
        List.of(skip, unskip, settings).forEach(OsUpdateCustomerScopeIT::assertForbiddenWithoutPermission);
        assertThat(collection("os_updates").find(new Document("skippedAt", new Document("$ne", null))).first())
                .isNull();
        assertThat(collection("os_update_settings").countDocuments()).isZero();
    }

    @Test
    void tenantWideChanges_callerWithEveryCustomer_stored() {
        // setup
        signIn(enforce("admin-1", BuiltInRole.ADMIN));

        // execution
        ExecutionResult skip = queryExecutor.execute(SKIP, Map.of("id", sharedId));
        ExecutionResult settings = queryExecutor.execute(SAVE_SETTINGS,
                Map.of("input", Map.of("addNewDevicesAutomatically", false)));

        // verifications
        assertThat(skip.getErrors()).isEmpty();
        assertThat(settings.getErrors()).isEmpty();
        assertThat(collection("os_updates").find(new Document("identifier", SHARED)).first())
                .satisfies(stored -> assertThat(stored.get("skippedAt")).isNotNull());
        assertThat(collection("os_update_settings").countDocuments()).isEqualTo(1);
    }

    private static Authentication limitedToA() {
        return enforce("tech-a", BuiltInRole.TECHNICIAN.getId(), BuiltInRole.TECHNICIAN.getTemplateLevels(),
                customers(ORG_A));
    }

    private static void signIn(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static void assertForbiddenWithoutPermission(ExecutionResult result) {
        assertThat(result.getErrors()).singleElement().extracting(GraphQLError::getExtensions)
                .satisfies(extensions -> assertThat(extensions)
                        .containsEntry("code", "FORBIDDEN")
                        .doesNotContainKey("permission"));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> osUpdates(Map<String, Object> filter) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("filter", filter);
        Map<String, Object> connection = (Map<String, Object>) data(OS_UPDATES, variables).get("osUpdates");
        return ((List<Map<String, Object>>) connection.get("edges")).stream()
                .map(edge -> (Map<String, Object>) edge.get("node"))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> osUpdateFilters(Map<String, Object> filter) {
        return (Map<String, Object>) data(OS_UPDATE_FILTERS, Map.of("filter", filter)).get("osUpdateFilters");
    }

    private Map<String, Object> data(String query, Map<String, Object> variables) {
        ExecutionResult result = queryExecutor.execute(query, variables);
        assertThat(result.getErrors()).as("GraphQL errors").isEmpty();
        return result.getData();
    }

    private MongoCollection<Document> collection(String name) {
        return mongoTemplate.getCollection(name);
    }

    private static Document machine(String machineId, String organizationId) {
        return new Document("machineId", machineId)
                .append("tenantId", TENANT_ID)
                .append("organizationId", organizationId)
                .append("status", "ONLINE")
                .append("hostname", "host-" + machineId)
                .append("osType", "WINDOWS");
    }

    private static Document osUpdate(String identifier) {
        return new Document("tenantId", TENANT_ID)
                .append("platform", "WINDOWS")
                .append("identifier", identifier)
                .append("displayName", "Update " + identifier)
                .append("classification", "SECURITY")
                .append("firstSeenAt", Date.from(Instant.parse("2026-11-20T09:00:00Z")));
    }

    private static Document osUpdateOnDevice(String machineId, String organizationId, String identifier,
                                             String status) {
        return new Document("tenantId", TENANT_ID)
                .append("machineId", machineId)
                .append("organizationId", organizationId)
                .append("platform", "WINDOWS")
                .append("identifier", identifier)
                .append("status", status);
    }
}
