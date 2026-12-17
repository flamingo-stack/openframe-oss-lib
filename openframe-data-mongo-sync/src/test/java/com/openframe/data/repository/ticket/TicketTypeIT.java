package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketType;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.publishing.persistence.OutboxEvent;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = TicketPublishingIT.TestApplication.class,
        properties = {"openframe.events.topics.tickets.enabled=true", "spring.data.mongodb.enabled=true",
                "openframe.events.enabled=true", "openframe.tenant-isolation.enabled=true"})
@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketTypeIT {

    private static final String TENANT_ID = "tenant-1";
    private static final String TICKETS = "tickets";
    private static final String LEGACY_ID = "ticket-without-type";
    private static final String SORT_FIELD = "_id";
    private static final String SORT_DIRECTION = "ASC";

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7")).withReplicaSet();

    @DynamicPropertySource
    static void mongoProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", MONGO::getReplicaSetUrl);
    }

    @Autowired private TicketRepository ticketRepository;
    @Autowired private TenantAwareMongoTemplate mongoTemplate;

    private String incidentId;
    private String supportRequestId;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(Ticket.class);
        mongoTemplate.dropCollection(OutboxEvent.class);
        mongoTemplate.createCollection(Ticket.class);
        mongoTemplate.createCollection(OutboxEvent.class);
        incidentId = ticketRepository.save(ticket(1, TicketType.INCIDENT)).getId();
        supportRequestId = ticketRepository.save(ticket(2, TicketType.SUPPORT_REQUEST)).getId();
        mongoTemplate.getCollection(TICKETS).insertOne(new Document("_id", LEGACY_ID)
                .append("tenantId", TENANT_ID)
                .append("ticketNumber", 3)
                .append("title", "Printer offline")
                .append("creationSource", TicketCreationSource.ADMIN_DASHBOARD.name()));
    }

    @Test
    void findById_storedTicketWithoutType_readsAsSupportRequest() {
        // execution
        Ticket legacy = ticketRepository.findById(LEGACY_ID).orElseThrow();
        Ticket incident = ticketRepository.findById(incidentId).orElseThrow();

        // verifications
        assertThat(mongoTemplate.getCollection(TICKETS).find(new Document("_id", LEGACY_ID)).first())
                .doesNotContainKey("type");
        assertThat(legacy.getType()).isEqualTo(TicketType.SUPPORT_REQUEST);
        assertThat(incident.getType()).isEqualTo(TicketType.INCIDENT);
    }

    @Test
    void buildTicketQuery_typesIncident_onlyIncidentTickets() {
        // setup
        Query query = queryFor(List.of(TicketType.INCIDENT));

        // execution
        List<String> listed = listedIds(query);
        long count = ticketRepository.countTickets(query);

        // verifications
        assertThat(listed).containsExactly(incidentId);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void buildTicketQuery_typesSupportRequest_ticketsWithoutTypeIncluded() {
        // setup
        Query query = queryFor(List.of(TicketType.SUPPORT_REQUEST));

        // execution
        List<String> listed = listedIds(query);
        long count = ticketRepository.countTickets(query);

        // verifications
        assertThat(listed).containsExactlyInAnyOrder(supportRequestId, LEGACY_ID);
        assertThat(count).isEqualTo(2);
    }

    @Test
    void buildTicketQuery_bothTypes_allTickets() {
        // setup
        Query query = queryFor(List.of(TicketType.INCIDENT, TicketType.SUPPORT_REQUEST));

        // execution
        List<String> listed = listedIds(query);
        long count = ticketRepository.countTickets(query);

        // verifications
        assertThat(listed).containsExactlyInAnyOrder(incidentId, supportRequestId, LEGACY_ID);
        assertThat(count).isEqualTo(3);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void buildTicketQuery_typesNullOrEmpty_allTickets(List<TicketType> types) {
        // setup
        Query query = queryFor(types);
        Query incidentQuery = queryFor(List.of(TicketType.INCIDENT));

        // execution
        List<String> listed = listedIds(query);
        List<String> incidents = listedIds(incidentQuery);

        // verifications
        assertThat(listed).containsExactlyInAnyOrder(incidentId, supportRequestId, LEGACY_ID);
        assertThat(incidents).containsExactly(incidentId);
    }

    @Test
    void buildTicketQuery_withoutFilter_allTickets() {
        // setup
        Query query = ticketRepository.buildTicketQuery(null, null, null, null);
        Query incidentQuery = queryFor(List.of(TicketType.INCIDENT));

        // execution
        List<String> listed = listedIds(query);
        List<String> incidents = listedIds(incidentQuery);

        // verifications
        assertThat(listed).containsExactlyInAnyOrder(incidentId, supportRequestId, LEGACY_ID);
        assertThat(incidents).containsExactly(incidentId);
    }

    private Query queryFor(List<TicketType> types) {
        TicketQueryFilter filter = TicketQueryFilter.builder().types(types).build();
        return ticketRepository.buildTicketQuery(filter, null, null, null);
    }

    private List<String> listedIds(Query query) {
        return ticketRepository.findTicketsWithCursor(query, new CursorPosition.None(), false, 10,
                        SORT_FIELD, SORT_DIRECTION).stream()
                .map(Ticket::getId)
                .toList();
    }

    private static Ticket ticket(int ticketNumber, TicketType type) {
        return Ticket.builder()
                .tenantId(TENANT_ID)
                .ticketNumber(ticketNumber)
                .title("Printer offline")
                .creationSource(TicketCreationSource.ADMIN_DASHBOARD)
                .type(type)
                .build();
    }
}
