package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.EmailTicketOwner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketOwner;
import com.openframe.data.document.ticket.TicketRequester;
import com.openframe.data.document.ticket.TicketRequesterMatch;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.publishing.persistence.OutboxEvent;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = TicketPublishingIT.TestApplication.class,
        properties = {"openframe.events.topics.tickets.enabled=true", "spring.data.mongodb.enabled=true",
                "openframe.events.enabled=true", "openframe.tenant-isolation.enabled=true"})
@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketAgentVisibilityIT {

    private static final String TENANT_ID = "tenant-1";
    private static final Instant CUT_OFF = Instant.parse("2026-10-20T10:00:00Z");
    private static final String LINKED_ACCOUNT = "account-1";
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

    private int lastTicketNumber;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(Ticket.class);
        mongoTemplate.dropCollection(OutboxEvent.class);
        mongoTemplate.createCollection(Ticket.class);
        mongoTemplate.createCollection(OutboxEvent.class);
    }

    @Test
    void agentTickets_ownerAndEmail_countAndPageInclusive() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", null, Set.of(LINKED_ACCOUNT));
        Instant createdAt = CUT_OFF.plusSeconds(60);
        List<String> visibleIds = List.of(
                save(ownerTicket(new ClientTicketOwner("machine-1", "org-b"), "org-b", createdAt)),
                save(ownerTicket(new ClientTicketOwner("machine-1", "org-b"), "org-b", createdAt)),
                save(ownerTicket(new ClientTicketOwner("machine-1", null), "org-b", createdAt)),
                save(emailTicket(LINKED_ACCOUNT, "org-b", createdAt)),
                save(emailTicket(LINKED_ACCOUNT, "org-b", createdAt)));
        save(ownerTicket(new ClientTicketOwner("machine-2", "org-b"), "org-b", createdAt));
        save(emailTicket("account-9", "org-b", createdAt));

        // execution
        long count = ticketRepository.countTickets(agentQuery(scope));
        List<Ticket> firstPage = ticketRepository.findTicketsWithCursor(agentQuery(scope), new CursorPosition.None(),
                false, 3, SORT_FIELD, SORT_DIRECTION);
        CursorPosition afterFirstPage = ticketRepository.keysetCursor(firstPage.getLast(), SORT_FIELD, SORT_DIRECTION);
        List<Ticket> secondPage = ticketRepository.findTicketsWithCursor(agentQuery(scope), afterFirstPage,
                false, 3, SORT_FIELD, SORT_DIRECTION);
        List<Ticket> listed = new ArrayList<>(firstPage);
        listed.addAll(secondPage);

        // verifications
        assertThat(count).isEqualTo(5);
        assertThat(firstPage).hasSize(3);
        assertThat(secondPage).hasSize(2);
        assertThat(listed).extracting(Ticket::getId).containsExactlyInAnyOrderElementsOf(visibleIds);
    }

    @Test
    void agentTickets_otherCustomerAndOldEmailTicket_listed() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope("machine-1", "org-b", CUT_OFF, Set.of(LINKED_ACCOUNT));
        List<String> visibleIds = List.of(
                save(emailTicket(LINKED_ACCOUNT, "org-a", CUT_OFF.plusSeconds(60))),
                save(emailTicket(LINKED_ACCOUNT, "org-b", CUT_OFF.minusSeconds(3600))),
                save(ownerTicket(new ClientTicketOwner("machine-1", "org-b"), "org-b", CUT_OFF.plusSeconds(60))));
        save(ownerTicket(new ClientTicketOwner("machine-1", "org-b"), "org-b", CUT_OFF.minusSeconds(3600)));

        // execution
        List<Ticket> listed = ticketRepository.findTicketsWithCursor(agentQuery(scope), new CursorPosition.None(),
                false, 10, SORT_FIELD, SORT_DIRECTION);

        // verifications
        assertThat(listed).extracting(Ticket::getId).containsExactlyInAnyOrderElementsOf(visibleIds);
    }

    private Query agentQuery(ClientOwnerScope scope) {
        return ticketRepository.buildTicketQuery(null, null, null, scope);
    }

    private String save(Ticket ticket) {
        lastTicketNumber++;
        ticket.setTicketNumber(lastTicketNumber);
        return ticketRepository.save(ticket).getId();
    }

    private static Ticket ownerTicket(TicketOwner owner, String organizationId, Instant createdAt) {
        return Ticket.builder()
                .tenantId(TENANT_ID)
                .title("Printer offline")
                .creationSource(TicketCreationSource.FAE_FORM)
                .owner(owner)
                .organizationId(organizationId)
                .createdAt(createdAt)
                .build();
    }

    private static Ticket emailTicket(String accountId, String organizationId, Instant createdAt) {
        TicketRequester requester = TicketRequester.builder()
                .accountId(accountId)
                .matchedBy(TicketRequesterMatch.EMAIL)
                .matchedAddress("ann@acme.com")
                .build();
        return Ticket.builder()
                .tenantId(TENANT_ID)
                .title("Printer offline")
                .creationSource(TicketCreationSource.EMAIL)
                .owner(new EmailTicketOwner("ann@acme.com"))
                .requester(requester)
                .organizationId(organizationId)
                .createdAt(createdAt)
                .build();
    }
}
