package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.publishing.persistence.OutboxEvent;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.Date;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = TicketPublishingIT.TestApplication.class,
        properties = {"openframe.events.topics.tickets.enabled=true", "spring.data.mongodb.enabled=true",
                "openframe.events.enabled=true", "openframe.tenant-isolation.enabled=true"})
@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketDedupKeyRepositoryIT {

    private static final String TENANT_ID = "tenant-1";
    private static final String TICKETS = "tickets";
    private static final String KEY = "s1:alert-7";
    private static final Instant CREATED = Instant.parse("2026-12-17T08:00:00Z");
    private static final Instant REPEAT = Instant.parse("2026-12-17T09:15:00.123Z");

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
    }

    @Test
    void recordRepeat_openTicket_countsTheRepeatAndStampsItsTime() {
        // setup
        insert("open", 1, TicketStatusKind.CUSTOM, true, 2);

        // execution
        Optional<Ticket> repeated = ticketRepository.recordRepeat(KEY, REPEAT);

        // verifications
        assertThat(repeated).isPresent();
        Ticket stored = ticketRepository.findById("open").orElseThrow();
        assertThat(stored.getRepeatCount()).isEqualTo(3);
        assertThat(stored.getLastRepeatAt()).isEqualTo(REPEAT);
        assertThat(stored.getLastActivityAt()).isEqualTo(REPEAT);
        assertThat(stored.getTitle()).isEqualTo("open");
        assertThat(repeated.get().getRepeatCount()).isEqualTo(3);
    }

    @Test
    void recordRepeat_firstRepeat_countStartsFromZero() {
        // setup
        insert("open", 1, TicketStatusKind.TECH_REQUIRED, true, null);

        // execution
        ticketRepository.recordRepeat(KEY, REPEAT);

        // verifications
        assertThat(ticketRepository.findById("open").orElseThrow().getRepeatCount()).isEqualTo(1);
    }

    @Test
    void recordRepeat_onlyClosedTicketsHoldTheKey_nothingFoundAndNothingChanged() {
        // setup
        insert("resolved", 1, TicketStatusKind.RESOLVED, true, 0);
        insert("archived", 2, TicketStatusKind.ARCHIVED, true, 0);

        // execution
        Optional<Ticket> repeated = ticketRepository.recordRepeat(KEY, REPEAT);

        // verifications
        assertThat(repeated).isEmpty();
        assertThat(ticketRepository.findById("resolved").orElseThrow().getRepeatCount()).isZero();
        assertThat(ticketRepository.findById("archived").orElseThrow().getRepeatCount()).isZero();
    }

    @Test
    void recordRepeat_openTicketWhoseKeyIsInactive_notFound() {
        // setup
        insert("reopened", 1, TicketStatusKind.CUSTOM, false, 0);

        // execution + verifications
        assertThat(ticketRepository.recordRepeat(KEY, REPEAT)).isEmpty();
    }

    @Test
    void isDedupKeyHeldByAnotherOpenTicket_anotherOpenHolder_true() {
        // setup
        insert("holder", 1, TicketStatusKind.CUSTOM, true, 0);
        insert("reopening", 2, TicketStatusKind.RESOLVED, true, 0);

        // execution + verifications
        assertThat(ticketRepository.isDedupKeyHeldByAnotherOpenTicket(KEY, "reopening")).isTrue();
    }

    @Test
    void isDedupKeyHeldByAnotherOpenTicket_onlyItselfOrClosedOnes_false() {
        // setup
        insert("reopening", 1, TicketStatusKind.CUSTOM, true, 0);
        insert("closed", 2, TicketStatusKind.RESOLVED, true, 0);

        // execution + verifications
        assertThat(ticketRepository.isDedupKeyHeldByAnotherOpenTicket(KEY, "reopening")).isFalse();
    }

    @Test
    void updateLastRepeatDigest_storesTheDigest() {
        // setup
        insert("open", 1, TicketStatusKind.CUSTOM, true, 1);

        // execution
        ticketRepository.updateLastRepeatDigest("open", "digest-2");

        // verifications
        assertThat(ticketRepository.findById("open").orElseThrow().getLastRepeatDigest()).isEqualTo("digest-2");
    }

    private void insert(String id, int ticketNumber, TicketStatusKind kind, boolean active, Integer repeatCount) {
        Document ticket = new Document("_id", id)
                .append("tenantId", TENANT_ID)
                .append("ticketNumber", ticketNumber)
                .append("title", id)
                .append("statusKind", kind.name())
                .append("dedupKey", KEY)
                .append("dedupKeyActive", active)
                .append("createdAt", Date.from(CREATED))
                .append("updatedAt", Date.from(CREATED));
        if (repeatCount != null) {
            ticket.append("repeatCount", repeatCount);
        }
        mongoTemplate.getCollection(TICKETS).insertOne(ticket);
    }
}
