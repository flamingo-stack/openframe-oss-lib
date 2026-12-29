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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The ticket list and its count with {@code unassigned}: a stored null and a missing assignee both count as none. */
@SpringBootTest(classes = TicketPublishingIT.TestApplication.class,
        properties = {"openframe.events.topics.tickets.enabled=true", "spring.data.mongodb.enabled=true",
                "openframe.events.enabled=true", "openframe.tenant-isolation.enabled=true"})
@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketUnassignedFilterIT {

    private static final String TENANT_ID = "tenant-1";
    private static final String TICKETS = "tickets";
    private static final String OPEN = "st-open";
    private static final String RESOLVED = "st-resolved";
    private static final String ME = "user-me";
    private static final String COLLEAGUE = "user-colleague";
    private static final String DELETED_USER = "user-deleted";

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
        insert("mine", 1, ME, true, OPEN, "printer");
        insert("colleagues", 2, COLLEAGUE, true, OPEN, "printer");
        insert("stored-null", 3, null, true, OPEN, "printer");
        insert("never-written", 4, null, false, OPEN, "laptop");
        insert("deleted-assignee", 5, DELETED_USER, true, OPEN, "printer");
        insert("resolved-unassigned", 6, null, false, RESOLVED, "printer");
    }

    @Test
    void buildTicketQuery_unassignedAlone_storedNullAndNeverWritten() {
        // setup
        Query query = query(TicketQueryFilter.builder().unassigned(true).build(), null);

        // execution
        List<String> listed = listedIds(query);
        long count = ticketRepository.countTickets(query);

        // verifications
        assertThat(listed).containsExactlyInAnyOrder("stored-null", "never-written", "resolved-unassigned");
        assertThat(count).isEqualTo(3);
    }

    @Test
    void buildTicketQuery_unassignedWithMe_myTicketsAndUnassigned() {
        // setup
        Query query = query(TicketQueryFilter.builder().assigneeIds(List.of(ME)).unassigned(true).build(), null);

        // execution
        List<String> listed = listedIds(query);
        long count = ticketRepository.countTickets(query);

        // verifications
        assertThat(listed).containsExactlyInAnyOrder("mine", "stored-null", "never-written", "resolved-unassigned");
        assertThat(count).isEqualTo(4);
    }

    @Test
    void buildTicketQuery_unassignedWithStatusAndSearch_narrowedFurther() {
        // setup
        TicketQueryFilter filter = TicketQueryFilter.builder()
                .assigneeIds(List.of(ME))
                .unassigned(true)
                .statusIds(List.of(OPEN))
                .build();
        Query query = query(filter, "printer");

        // execution
        List<String> listed = listedIds(query);
        long count = ticketRepository.countTickets(query);

        // verifications
        assertThat(listed).containsExactlyInAnyOrder("mine", "stored-null");
        assertThat(count).isEqualTo(2);
    }

    @Test
    void buildTicketQuery_unassignedFalse_sameAsWithoutIt() {
        // setup
        Query withFalse = query(TicketQueryFilter.builder().assigneeIds(List.of(ME)).unassigned(false).build(), null);
        Query without = query(TicketQueryFilter.builder().assigneeIds(List.of(ME)).build(), null);

        // execution
        List<String> listedWithFalse = listedIds(withFalse);
        List<String> listedWithout = listedIds(without);

        // verifications
        assertThat(listedWithFalse).containsExactly("mine").isEqualTo(listedWithout);
    }

    private Query query(TicketQueryFilter filter, String search) {
        return ticketRepository.buildTicketQuery(filter, search, null, null);
    }

    private List<String> listedIds(Query query) {
        return ticketRepository.findTicketsWithCursor(query, new CursorPosition.None(), false, 20, "_id", "ASC")
                .stream()
                .map(Ticket::getId)
                .toList();
    }

    private void insert(String id, int ticketNumber, String assignedTo, boolean writeAssignee, String statusId,
                        String title) {
        Document ticket = new Document("_id", id)
                .append("tenantId", TENANT_ID)
                .append("ticketNumber", ticketNumber)
                .append("title", title + " " + id)
                .append("statusId", statusId);
        if (writeAssignee) {
            ticket.append("assignedTo", assignedTo);
        }
        mongoTemplate.getCollection(TICKETS).insertOne(ticket);
    }
}
