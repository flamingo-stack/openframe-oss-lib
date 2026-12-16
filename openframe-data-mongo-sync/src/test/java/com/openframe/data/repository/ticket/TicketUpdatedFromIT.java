package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.publishing.persistence.OutboxEvent;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = TicketPublishingIT.TestApplication.class,
        properties = {"openframe.events.topics.tickets.enabled=true", "spring.data.mongodb.enabled=true",
                "openframe.events.enabled=true", "openframe.tenant-isolation.enabled=true"})
@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketUpdatedFromIT {

    private static final String TENANT_ID = "tenant-1";
    private static final String TICKETS = "tickets";
    private static final Instant FROM = Instant.parse("2026-12-10T12:00:00Z");
    private static final Instant BEFORE = FROM.minusSeconds(3600);
    private static final Instant AFTER = FROM.plusSeconds(3600);

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7")).withReplicaSet();

    @DynamicPropertySource
    static void mongoProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", MONGO::getReplicaSetUrl);
    }

    @Autowired private TicketRepository ticketRepository;
    @Autowired private TenantAwareMongoTemplate mongoTemplate;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(Ticket.class);
        mongoTemplate.dropCollection(OutboxEvent.class);
        mongoTemplate.createCollection(Ticket.class);
        mongoTemplate.createCollection(OutboxEvent.class);
        insert("untouched", 1, BEFORE, BEFORE);
        insert("edited", 2, AFTER, BEFORE);
        insert("new-message", 3, BEFORE, AFTER);
        insert("edited-at-the-boundary", 4, FROM, null);
        insert("never-active", 5, BEFORE, null);
    }

    @Test
    void buildTicketQuery_updatedFrom_ticketsEditedOrWithActivityFromThatTime() {
        // setup
        Query query = ticketRepository.buildTicketQuery(TicketQueryFilter.builder().updatedFrom(FROM).build(),
                null, null, null);

        // execution
        List<String> listed = listedIds(query);
        long count = ticketRepository.countTickets(query);

        // verifications
        assertThat(listed).containsExactlyInAnyOrder("edited", "new-message", "edited-at-the-boundary");
        assertThat(count).isEqualTo(3);
    }

    @Test
    void buildTicketQuery_updatedFromWithSearch_bothApply() {
        // setup
        Query query = ticketRepository.buildTicketQuery(TicketQueryFilter.builder().updatedFrom(FROM).build(),
                "message", null, null);

        // execution
        List<String> listed = listedIds(query);

        // verifications
        assertThat(listed).containsExactly("new-message");
    }

    private List<String> listedIds(Query query) {
        return ticketRepository.findTicketsWithCursor(query, new CursorPosition.None(), false, 10, "_id", "ASC")
                .stream()
                .map(Ticket::getId)
                .toList();
    }

    private void insert(String id, int ticketNumber, Instant updatedAt, Instant lastActivityAt) {
        Document ticket = new Document("_id", id)
                .append("tenantId", TENANT_ID)
                .append("ticketNumber", ticketNumber)
                .append("title", id)
                .append("updatedAt", Date.from(updatedAt));
        if (lastActivityAt != null) {
            ticket.append("lastActivityAt", Date.from(lastActivityAt));
        }
        mongoTemplate.getCollection(TICKETS).insertOne(ticket);
    }
}
