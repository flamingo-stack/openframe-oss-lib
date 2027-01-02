package com.openframe.data.repository.device.publishing;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusDefinition;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.ticket.TicketProjectionRepository;
import com.openframe.publishing.api.model.PublishedRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class MachineOnClientTicketsPersonIT {

    private static final String TENANT = "tenant-a";
    private static final String MACHINE = "machine-1";
    private static final String PREVIOUS_CUSTOMER = "org-a";
    private static final String CURRENT_CUSTOMER = "org-b";
    private static final String PERSON = "profile-1";
    private static final String TICKET_OF_A_PERSON = "ticket-1-person";
    private static final String TICKET_OF_NOBODY = "ticket-2-nobody";
    private static final int BATCH = 10;

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7"));

    private MongoClient client;
    private MongoTemplate mongo;
    private MachineOnClientTicketsProjection projection;
    private PublishedRecord<MachineEvent> machineMoved;

    @BeforeEach
    void setUp() {
        client = MongoClients.create(MONGO.getConnectionString());
        mongo = new MongoTemplate(client, "tickets-after-a-device-move");
        mongo.getDb().drop();
        projection = new MachineOnClientTicketsProjection(new TicketProjectionRepository(mongo),
                mock(MachineRepository.class));
        Machine machine = new Machine();
        machine.setTenantId(TENANT);
        machine.setMachineId(MACHINE);
        machine.setOrganizationId(CURRENT_CUSTOMER);
        mongo.save(machine);
        mongo.save(TicketStatusDefinition.builder().tenantId(TENANT).kind(TicketStatusKind.ARCHIVED).build());
        saveTicketOfThePreviousCustomer(TICKET_OF_A_PERSON, PERSON);
        saveTicketOfThePreviousCustomer(TICKET_OF_NOBODY, null);
        MachineEvent event = MachineEvent.builder().machineId(MACHINE).organizationId(CURRENT_CUSTOMER).build();
        machineMoved = PublishedRecord.<MachineEvent>builder().tenantId(TENANT).version(1).event(event).build();
    }

    @AfterEach
    void tearDown() {
        client.close();
    }

    @Test
    void apply_deviceMovedToAnotherCustomer_onlyTicketsWithoutAPersonArchived() {
        // execution
        projection.apply(machineMoved);

        // verifications
        assertThat(statusOf(TICKET_OF_A_PERSON)).isEqualTo(TicketStatusKind.TECH_REQUIRED);
        assertThat(statusOf(TICKET_OF_NOBODY)).isEqualTo(TicketStatusKind.ARCHIVED);
    }

    @Test
    void countChanges_deviceMovedToAnotherCustomer_onlyTicketsWithoutAPersonCounted() {
        // execution
        long changes = projection.countChanges(machineMoved, BATCH);

        // verifications
        assertThat(changes).isEqualTo(1);
    }

    @Test
    void applyBatch_deviceMovedToAnotherCustomer_onlyTicketsWithoutAPersonArchived() {
        // execution
        String lastId = projection.applyBatch(machineMoved, null, BATCH);

        // verifications
        assertThat(lastId).isEqualTo(TICKET_OF_NOBODY);
        assertThat(statusOf(TICKET_OF_A_PERSON)).isEqualTo(TicketStatusKind.TECH_REQUIRED);
        assertThat(statusOf(TICKET_OF_NOBODY)).isEqualTo(TicketStatusKind.ARCHIVED);
    }

    private void saveTicketOfThePreviousCustomer(String ticketId, String personId) {
        mongo.save(Ticket.builder()
                .id(ticketId)
                .tenantId(TENANT)
                .statusKind(TicketStatusKind.TECH_REQUIRED)
                .owner(new ClientTicketOwner(MACHINE, PREVIOUS_CUSTOMER, personId))
                .build());
    }

    private TicketStatusKind statusOf(String ticketId) {
        return mongo.findById(ticketId, Ticket.class).getStatusKind();
    }
}
