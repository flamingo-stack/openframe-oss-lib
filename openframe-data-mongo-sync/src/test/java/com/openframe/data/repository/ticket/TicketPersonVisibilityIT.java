package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.AdminTicketOwner;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.EmailTicketOwner;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketOwner;
import com.openframe.data.document.ticket.TicketRequester;
import com.openframe.data.document.ticket.TicketRequesterMatch;
import com.openframe.data.model.ClientOwnerScope;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.publishing.persistence.OutboxEvent;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(classes = TicketPublishingIT.TestApplication.class,
        properties = {"openframe.events.topics.tickets.enabled=true", "spring.data.mongodb.enabled=true",
                "openframe.events.enabled=true", "openframe.tenant-isolation.enabled=true"})
@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketPersonVisibilityIT {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE = "machine-1";
    private static final String OTHER_MACHINE = "machine-2";
    private static final String CUSTOMER = "org-b";
    private static final String OTHER_CUSTOMER = "org-a";
    private static final String PERSON = "profile-1";
    private static final String OTHER_PERSON = "profile-2";
    private static final String FOLDED_PERSON = "profile-folded";
    private static final String LINKED_ACCOUNT = "account-1";
    private static final String OWN_ACCOUNT = "account-own";
    private static final String OTHER_TENANT_TICKET = "ticket-of-tenant-2";
    private static final String INDEX = "tenant_owner_person";
    private static final Instant ASSIGNED_AT = Instant.parse("2026-10-20T10:00:00Z");
    private static final Instant BEFORE_ASSIGNMENT = ASSIGNED_AT.minusSeconds(3600);
    private static final Instant AFTER_ASSIGNMENT = ASSIGNED_AT.plusSeconds(3600);

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7")).withReplicaSet();

    @Autowired private TicketRepository ticketRepository;
    @Autowired private TenantAwareMongoTemplate mongoTemplate;

    private int lastTicketNumber;

    @DynamicPropertySource
    static void mongoProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", MONGO::getReplicaSetUrl);
    }

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(Ticket.class);
        mongoTemplate.dropCollection(OutboxEvent.class);
        mongoTemplate.createCollection(Ticket.class);
        mongoTemplate.createCollection(OutboxEvent.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("visibilityCases")
    void allowsAndListQuery_sameTicketAndScope_sameAnswer(String name, ClientOwnerScope scope, Ticket ticket,
                                                          boolean visible) {
        // setup
        String ticketId = save(ticket);
        Ticket stored = ticketRepository.findById(ticketId).orElseThrow();

        // execution
        boolean allowedInMemory = scope.allows(stored);
        List<Ticket> listed = mongoTemplate.find(agentQuery(scope), Ticket.class);

        // verifications
        assertThat(allowedInMemory).as("the rule in memory").isEqualTo(visible);
        assertThat(listed.stream().anyMatch(found -> found.getId().equals(ticketId)))
                .as("the list query")
                .isEqualTo(visible);
    }

    @Test
    void agentTickets_personSignedInOnAnotherDevice_theirTicketsAndThatDevicesTicketsWithoutAPerson() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(OTHER_MACHINE, CUSTOMER, null).withPerson(PERSON);
        List<String> visibleIds = List.of(
                save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON), AFTER_ASSIGNMENT)),
                save(clientTicket(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER, PERSON), AFTER_ASSIGNMENT)),
                save(clientTicket(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER), AFTER_ASSIGNMENT)));
        save(clientTicket(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER, OTHER_PERSON), AFTER_ASSIGNMENT));
        save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER), AFTER_ASSIGNMENT));

        // execution
        long count = ticketRepository.countTickets(agentQuery(scope));
        List<Ticket> listed = mongoTemplate.find(agentQuery(scope), Ticket.class);

        // verifications
        assertThat(count).isEqualTo(3);
        assertThat(listed).extracting(Ticket::getId).containsExactlyInAnyOrderElementsOf(visibleIds);
    }

    @Test
    void agentTickets_nobodySignedIn_ticketsOfTheDeviceThatStoreAPersonAreNotListed() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, null, Set.of(LINKED_ACCOUNT));
        List<String> visibleIds = List.of(
                save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER), AFTER_ASSIGNMENT)),
                save(emailTicket(LINKED_ACCOUNT)));
        save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON), AFTER_ASSIGNMENT));

        // execution
        List<Ticket> listed = mongoTemplate.find(agentQuery(scope), Ticket.class);

        // verifications
        assertThat(listed).extracting(Ticket::getId).containsExactlyInAnyOrderElementsOf(visibleIds);
    }

    @Test
    void agentTickets_ticketsOfThePersonAtAnotherTenant_notListed() {
        // setup
        ClientOwnerScope scope = new ClientOwnerScope(MACHINE, CUSTOMER, null).withPerson(PERSON);
        ticketOfAnotherTenant(PERSON);
        String ownTicket = save(clientTicket(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER, PERSON), AFTER_ASSIGNMENT));

        // execution
        List<Ticket> listed = mongoTemplate.find(agentQuery(scope), Ticket.class);

        // verifications
        assertThat(listed).extracting(Ticket::getId).containsExactly(ownTicket);
    }

    @Test
    void agentTickets_manyTicketsAndSomebodySignedIn_personBranchReadsThePartialIndex() {
        // setup
        ensureIndexes();
        save(clientTicket(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER, PERSON), AFTER_ASSIGNMENT));
        save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER), AFTER_ASSIGNMENT));
        Document ofThePerson = new Document("tenantId", TENANT_ID).append("owner.personId", PERSON);

        // execution
        Document plan = mongoTemplate.getCollection("tickets").find(ofThePerson).explain();

        // verifications
        assertThat(plan.toJson()).contains(INDEX);
    }

    @Test
    void moveOwnerPerson_severalOlderIds_theirTicketsPointToTheKeptPersonAndOthersStay() {
        // setup
        String ofFolded = save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, FOLDED_PERSON), AFTER_ASSIGNMENT));
        String ofSomeoneElse =
                save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, OTHER_PERSON), AFTER_ASSIGNMENT));
        String withoutAPerson = save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER), AFTER_ASSIGNMENT));

        // execution
        long moved = ticketRepository.moveOwnerPerson(List.of(FOLDED_PERSON, "profile-folded-earlier"), PERSON);

        // verifications
        assertThat(moved).isEqualTo(1);
        assertThat(ownerOf(ofFolded)).isEqualTo(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON));
        assertThat(ownerOf(ofSomeoneElse)).isEqualTo(new ClientTicketOwner(MACHINE, CUSTOMER, OTHER_PERSON));
        assertThat(ownerOf(withoutAPerson)).isEqualTo(new ClientTicketOwner(MACHINE, CUSTOMER));
    }

    @Test
    void moveOwnerPerson_sameOlderIdAtAnotherTenant_untouched() {
        // setup
        ticketOfAnotherTenant(FOLDED_PERSON);
        save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, FOLDED_PERSON), AFTER_ASSIGNMENT));

        // execution
        long moved = ticketRepository.moveOwnerPerson(List.of(FOLDED_PERSON), PERSON);

        // verifications
        assertThat(moved).isEqualTo(1);
        Document untouched =
                mongoTemplate.getCollection("tickets").find(new Document("_id", OTHER_TENANT_TICKET)).first();
        assertThat(untouched.get("owner", Document.class)).containsEntry("personId", FOLDED_PERSON);
    }

    @Test
    void moveOwnerPerson_ticketMovedToTheKeptPerson_requesterLeftAsItWas() {
        // setup
        Ticket ticket = clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, FOLDED_PERSON), AFTER_ASSIGNMENT);
        RequesterPerson requester = RequesterPerson.of(FOLDED_PERSON, RequesterSource.FAE_SIGN_IN);
        ticket.setRequesterPerson(requester);
        String ticketId = save(ticket);

        // execution
        ticketRepository.moveOwnerPerson(List.of(FOLDED_PERSON), PERSON);

        // verifications
        assertThat(ticketRepository.findById(ticketId).orElseThrow().getRequesterPerson()).isEqualTo(requester);
    }

    @Test
    void moveOwnerPerson_ticketMoved_versionRaisedAndUpdatedAtLeft() {
        // setup
        String ticketId = save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, FOLDED_PERSON), AFTER_ASSIGNMENT));
        Ticket before = ticketRepository.findById(ticketId).orElseThrow();

        // execution
        ticketRepository.moveOwnerPerson(List.of(FOLDED_PERSON), PERSON);

        // verifications
        assertThat(ticketRepository.findById(ticketId).orElseThrow())
                .extracting(Ticket::getVersion, Ticket::getUpdatedAt)
                .containsExactly(before.getVersion() + 1, before.getUpdatedAt());
    }

    @Test
    void moveOwnerPerson_olderCopySavedAfterwards_refusedSoTheMovedPersonStays() {
        // setup
        String ticketId = save(clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, FOLDED_PERSON), AFTER_ASSIGNMENT));
        Ticket olderCopy = ticketRepository.findById(ticketId).orElseThrow();
        ticketRepository.moveOwnerPerson(List.of(FOLDED_PERSON), PERSON);

        // execution
        OptimisticLockingFailureException refused = assertThrows(OptimisticLockingFailureException.class,
                () -> ticketRepository.save(olderCopy));

        // verifications
        assertThat(refused.getMessage()).isNotBlank();
        assertThat(ownerOf(ticketId)).isEqualTo(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON));
    }

    private Query agentQuery(ClientOwnerScope scope) {
        return ticketRepository.buildTicketQuery(null, null, null, scope);
    }

    private TicketOwner ownerOf(String ticketId) {
        return ticketRepository.findById(ticketId).orElseThrow().getOwner();
    }

    private String save(Ticket ticket) {
        lastTicketNumber++;
        ticket.setTicketNumber(lastTicketNumber);
        return ticketRepository.save(ticket).getId();
    }

    private void ticketOfAnotherTenant(String personId) {
        Document owner = new Document("ticketOwnerType", "CLIENT")
                .append("machineId", OTHER_MACHINE)
                .append("personId", personId);
        mongoTemplate.getCollection("tickets").insertOne(new Document("_id", OTHER_TENANT_TICKET)
                .append("tenantId", "tenant-2")
                .append("owner", owner));
    }

    private void ensureIndexes() {
        IndexOperations indexOperations = mongoTemplate.indexOps(Ticket.class);
        new MongoPersistentEntityIndexResolver(mongoTemplate.getConverter().getMappingContext())
                .resolveIndexFor(Ticket.class)
                .forEach(indexOperations::createIndex);
    }

    private static Ticket clientTicket(TicketOwner owner, Instant createdAt) {
        return Ticket.builder()
                .tenantId(TENANT_ID)
                .title("Printer offline")
                .creationSource(TicketCreationSource.FAE_DIALOG)
                .owner(owner)
                .organizationId(CUSTOMER)
                .createdAt(createdAt)
                .build();
    }

    private static Ticket requestedBy(TicketOwner owner, String personId, RequesterSource source) {
        Ticket ticket = clientTicket(owner, AFTER_ASSIGNMENT);
        ticket.setRequesterPerson(RequesterPerson.of(personId, source));
        return ticket;
    }

    private static Ticket emailTicket(String accountId) {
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
                .organizationId(CUSTOMER)
                .createdAt(BEFORE_ASSIGNMENT)
                .build();
    }

    private static Stream<Arguments> visibilityCases() {
        ClientOwnerScope nobody = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT);
        ClientOwnerScope person = nobody.withPerson(PERSON);
        ClientOwnerScope linkedPerson = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT, Set.of(LINKED_ACCOUNT))
                .withPerson(PERSON, Set.of(OWN_ACCOUNT));
        ClientOwnerScope linkedNobody = new ClientOwnerScope(MACHINE, CUSTOMER, ASSIGNED_AT, Set.of(LINKED_ACCOUNT));
        return Stream.of(
                Arguments.of("own ticket on this device", person,
                        clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON), AFTER_ASSIGNMENT), true),
                Arguments.of("own ticket made on another device", person,
                        clientTicket(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER, PERSON), AFTER_ASSIGNMENT), true),
                Arguments.of("own ticket made at another customer", person,
                        clientTicket(new ClientTicketOwner(OTHER_MACHINE, OTHER_CUSTOMER, PERSON), AFTER_ASSIGNMENT),
                        true),
                Arguments.of("own ticket from before this device was assigned", person,
                        clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON), BEFORE_ASSIGNMENT), true),
                Arguments.of("own ticket on a device with linked accounts", linkedPerson,
                        clientTicket(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER, PERSON), BEFORE_ASSIGNMENT), true),
                Arguments.of("another person's ticket on this device", person,
                        clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, OTHER_PERSON), AFTER_ASSIGNMENT), false),
                Arguments.of("a person's ticket on this device, nobody signed in", nobody,
                        clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON), AFTER_ASSIGNMENT), false),
                Arguments.of("a person's ticket, nobody signed in, linked accounts", linkedNobody,
                        clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER, PERSON), AFTER_ASSIGNMENT), false),
                Arguments.of("device ticket without a person, somebody signed in", person,
                        clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER), AFTER_ASSIGNMENT), true),
                Arguments.of("device ticket without a person, nobody signed in", nobody,
                        clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER), AFTER_ASSIGNMENT), true),
                Arguments.of("device ticket without a person and without a customer snapshot", person,
                        clientTicket(new ClientTicketOwner(MACHINE, null), AFTER_ASSIGNMENT), true),
                Arguments.of("another device's ticket without a person", person,
                        clientTicket(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER), AFTER_ASSIGNMENT), false),
                Arguments.of("device ticket without a person from before the assignment", person,
                        clientTicket(new ClientTicketOwner(MACHINE, CUSTOMER), BEFORE_ASSIGNMENT), false),
                Arguments.of("device ticket without a person made at the previous customer", person,
                        clientTicket(new ClientTicketOwner(MACHINE, OTHER_CUSTOMER), AFTER_ASSIGNMENT), false),
                Arguments.of("another device's ticket whose requester a technician picked", person,
                        requestedBy(new ClientTicketOwner(OTHER_MACHINE, CUSTOMER), PERSON,
                                RequesterSource.TECHNICIAN_PICK), false),
                Arguments.of("technician's ticket whose requester is the signed-in person", person,
                        requestedBy(new AdminTicketOwner("admin-1"), PERSON, RequesterSource.TECHNICIAN_PICK), false),
                Arguments.of("email ticket of an unlinked account whose sender is the signed-in person", linkedPerson,
                        emailTicketFrom("account-9", PERSON), false),
                Arguments.of("email ticket of an account linked to the device, somebody signed in", linkedPerson,
                        emailTicket(LINKED_ACCOUNT), false),
                Arguments.of("email ticket of the signed-in person's own account on a device not linked to it",
                        linkedPerson, emailTicket(OWN_ACCOUNT), true),
                Arguments.of("email ticket of the signed-in person's own account, nobody signed in", linkedNobody,
                        emailTicket(OWN_ACCOUNT), false),
                Arguments.of("email ticket of a linked account, nobody signed in", linkedNobody,
                        emailTicket(LINKED_ACCOUNT), true));
    }

    private static Ticket emailTicketFrom(String accountId, String senderPersonId) {
        Ticket ticket = emailTicket(accountId);
        ticket.setRequesterPerson(RequesterPerson.of(senderPersonId, RequesterSource.EMAIL_SENDER));
        return ticket;
    }
}
