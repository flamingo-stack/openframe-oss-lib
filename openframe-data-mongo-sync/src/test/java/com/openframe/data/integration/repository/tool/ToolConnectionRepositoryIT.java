package com.openframe.data.integration.repository.tool;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.ReadPreference;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.repository.organization.CustomOrganizationRepositoryImpl;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.organization.OrganizationRepository.OrganizationId;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.repository.tool.model.ToolConnectionAgentIdView;
import org.bson.BsonDocument;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.parallel.Execution;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.data.repository.core.support.RepositoryComposition.RepositoryFragments;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
@Execution(CONCURRENT)
class ToolConnectionRepositoryIT extends BaseMongoIntegrationTest {

    private static final String DATABASE = "tool_connection_" + UUID.randomUUID();
    private static final String READ_PREFERENCE = "$readPreference";
    private static final String SECONDARY_PREFERRED = "secondaryPreferred";
    private static final String PROJECTION = "projection";
    private static final String CUSTOMER = "customer";
    private static final String FOREIGN_CUSTOMER = "foreign-customer";

    private static MongoClient client;
    private static MongoTemplate template;
    private static ToolConnectionRepository repository;

    @BeforeAll
    static void setUp() {
        client = MongoClients.create(mongoUri());
        template = new MongoTemplate(client, DATABASE);
        MongoRepositoryFactory factory = new MongoRepositoryFactory(template);
        repository = factory.getRepository(ToolConnectionRepository.class);
    }

    @AfterAll
    static void tearDown() {
        template.getDb().drop();
        client.close();
    }

    @Test
    void findByTenantIdAndMachineIdInAndToolTypeAndStatus_onlyTheGivenMachinesConnectedFleetRowsOfTheTenant() {
        // setup
        String tenant = UUID.randomUUID().toString();
        save(tenant, "m-1", ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);
        save(tenant, "m-2", ToolType.FLEET_MDM, ConnectionStatus.DISCONNECTED);
        save(tenant, "m-3", ToolType.MESHCENTRAL, ConnectionStatus.CONNECTED);
        save(tenant, "m-4", ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);
        save(UUID.randomUUID().toString(), "m-1", ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);

        // execution
        List<ToolConnection> connections = repository.findByTenantIdAndMachineIdInAndToolTypeAndStatus(
                tenant, List.of("m-1", "m-2", "m-3"), ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);

        // verifications
        assertThat(connections).extracting(ToolConnection::getTenantId, ToolConnection::getMachineId)
                .containsExactly(tuple(tenant, "m-1"));
    }

    @Test
    void findByTenantIdAndMachineIdInAndToolType_readsOnlyTheMachineAndHostIdOfTheTenantsFleetRows() {
        // setup
        String tenant = UUID.randomUUID().toString();
        save(tenant, "m-1", ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);
        save(tenant, "m-2", ToolType.FLEET_MDM, ConnectionStatus.DISCONNECTED);
        save(tenant, "m-3", ToolType.MESHCENTRAL, ConnectionStatus.CONNECTED);
        save(tenant, "m-4", ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);
        save(UUID.randomUUID().toString(), "m-1", ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);
        FindCommands commands = new FindCommands();
        MongoClientSettings settings = MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(mongoUri())).addCommandListener(commands).build();
        List<ToolConnectionAgentIdView> connections;

        // execution
        try (MongoClient observed = MongoClients.create(settings)) {
            connections = new MongoRepositoryFactory(new MongoTemplate(observed, DATABASE))
                    .getRepository(ToolConnectionRepository.class)
                    .findByTenantIdAndMachineIdInAndToolType(tenant, List.of("m-1", "m-2", "m-3"), ToolType.FLEET_MDM);
        }

        // verifications
        assertThat(connections).extracting(ToolConnectionAgentIdView::getMachineId,
                ToolConnectionAgentIdView::getAgentToolId).containsExactlyInAnyOrder(tuple("m-1", "42"), tuple("m-2", "42"));
        assertThat(commands.projections).singleElement()
                .satisfies(projection -> assertThat(projection.keySet()).contains("machineId", "agentToolId")
                        .isSubsetOf("machineId", "agentToolId", "_id"));
    }

    @Test
    void fleetProfileReads_useDefaultPreferenceForBulkConnections() {
        String tenant = UUID.randomUUID().toString();
        save(tenant, "m-1", ToolType.FLEET_MDM, ConnectionStatus.CONNECTED);
        template.insert(Organization.builder().tenantId(tenant).organizationId(CUSTOMER).build());
        template.insert(Organization.builder().tenantId(UUID.randomUUID().toString())
                .organizationId(FOREIGN_CUSTOMER).build());

        FindCommands commands = new FindCommands();
        MongoClientSettings settings = MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(mongoUri()))
                .readPreference(ReadPreference.secondaryPreferred()).addCommandListener(commands).build();
        try (MongoClient observed = MongoClients.create(settings)) {
            verifyProfileReads(new MongoTemplate(observed, DATABASE), tenant);
        }

        assertThat(commands.readPreferences).hasSize(4);
        assertThat(List.of(commands.readPreferences.getFirst(), commands.readPreferences.get(2)))
                .containsOnly(SECONDARY_PREFERRED);
        // A direct connection to a replica-set primary sends primaryPreferred on the wire for logical primary reads.
        assertThat(List.of(commands.readPreferences.get(1), commands.readPreferences.getLast()))
                .allMatch(mode -> List.of("primary", "primaryPreferred").contains(mode));
        assertThat(commands.projections.getLast()).isEqualTo(BsonDocument.parse("{organizationId: 1, _id: 0}"));
    }

    private static void verifyProfileReads(MongoTemplate observed, String tenant) {
        MongoRepositoryFactory repositories = new MongoRepositoryFactory(observed);
        ToolConnectionRepository connections = repositories.getRepository(ToolConnectionRepository.class);
        OrganizationRepository organizations = repositories.getRepository(OrganizationRepository.class,
                RepositoryFragments.just(new CustomOrganizationRepositoryImpl(observed)));
        assertThat(connections.findFirstByTenantIdAndToolTypeAndAgentToolIdOrderByConnectedAtDesc(
                tenant, ToolType.FLEET_MDM, "42")).isPresent();
        assertThat(connections.findFirstOnPrimaryByTenantIdAndToolTypeAndAgentToolIdOrderByConnectedAtDesc(
                tenant, ToolType.FLEET_MDM, "42")).isPresent();
        assertThat(connections.findByTenantIdAndMachineIdInAndToolTypeAndStatus(
                tenant, List.of("m-1"), ToolType.FLEET_MDM, ConnectionStatus.CONNECTED)).hasSize(1);
        assertThat(organizations.findOrganizationIdsOnPrimaryByTenantIdAndOrganizationIdIn(
                tenant, List.of(CUSTOMER, FOREIGN_CUSTOMER))).containsExactly(new OrganizationId(CUSTOMER));
    }

    private ToolConnection save(String tenantId, String machineId, ToolType toolType, ConnectionStatus status) {
        ToolConnection connection = new ToolConnection();
        connection.setTenantId(tenantId);
        connection.setMachineId(machineId);
        connection.setToolType(toolType);
        connection.setStatus(status);
        connection.setAgentToolId("42");
        return template.save(connection);
    }

    private static class FindCommands implements CommandListener {

        private final List<String> readPreferences = new ArrayList<>();
        private final List<BsonDocument> projections = new ArrayList<>();

        @Override
        public void commandStarted(CommandStartedEvent event) {
            if ("find".equals(event.getCommandName())) {
                BsonDocument preference = event.getCommand().getDocument(READ_PREFERENCE, new BsonDocument());
                readPreferences.add(preference.isEmpty() ? "primary" : preference.getString("mode").getValue());
                projections.add(event.getCommand().getDocument(PROJECTION, new BsonDocument()));
            }
        }
    }
}
