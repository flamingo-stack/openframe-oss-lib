package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.filter.TicketQueryFilter;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.List;

import static com.openframe.data.document.ticket.RequesterSource.EMAIL_SENDER;
import static com.openframe.data.document.ticket.RequesterSource.TECHNICIAN_PICK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(classes = TicketPublishingIT.TestApplication.class,
        properties = {"openframe.events.topics.tickets.enabled=true", "spring.data.mongodb.enabled=true",
                "openframe.events.enabled=true", "openframe.tenant-isolation.enabled=true"})
@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketRequesterRepositoryIT {

    private static final String KEPT = "profile-kept";
    private static final String FOLDED = "profile-folded";
    private static final String FOLDED_EARLIER = "profile-folded-earlier";
    private static final String SOMEONE_ELSE = "profile-someone-else";
    private static final String OTHER_TENANT_TICKET = "ticket-of-tenant-2";
    private static final String INDEX = "tenant_requester_profile";

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7")).withReplicaSet();

    @Autowired private TicketRepository ticketRepository;
    @Autowired private TenantAwareMongoTemplate mongoTemplate;

    private int nextNumber = 1;

    @DynamicPropertySource
    static void mongoProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", MONGO::getReplicaSetUrl);
    }

    @BeforeEach
    void setUp() {
        mongoTemplate.remove(new Query(), Ticket.class);
        mongoTemplate.getCollection("tickets").deleteMany(new Document());
    }

    @Test
    void moveRequester_severalIds_everyTicketPointsToTheKeptPersonWithItsSource() {
        // setup
        Ticket byEmail = saved(FOLDED, EMAIL_SENDER);
        Ticket picked = saved(FOLDED_EARLIER, TECHNICIAN_PICK);
        Ticket other = saved(SOMEONE_ELSE, TECHNICIAN_PICK);

        // execution
        long moved = ticketRepository.moveRequester(List.of(FOLDED, FOLDED_EARLIER), KEPT);

        // verifications
        assertThat(moved).isEqualTo(2);
        assertThat(stored(byEmail).getRequesterPerson()).isEqualTo(RequesterPerson.of(KEPT, EMAIL_SENDER));
        assertThat(stored(picked).getRequesterPerson()).isEqualTo(RequesterPerson.of(KEPT, TECHNICIAN_PICK));
        assertThat(stored(other).getRequesterPerson()).isEqualTo(RequesterPerson.of(SOMEONE_ELSE, TECHNICIAN_PICK));
    }

    @Test
    void moveRequester_ticketMoved_versionRaisedAndUpdatedAtLeft() {
        // setup
        Ticket ticket = saved(FOLDED, EMAIL_SENDER);
        Ticket before = stored(ticket);

        // execution
        ticketRepository.moveRequester(List.of(FOLDED), KEPT);

        // verifications
        assertThat(stored(ticket))
                .extracting(Ticket::getVersion, Ticket::getUpdatedAt)
                .containsExactly(before.getVersion() + 1, before.getUpdatedAt());
    }

    @Test
    void moveRequester_olderCopySavedAfterwards_refused() {
        // setup
        Ticket olderCopy = stored(saved(FOLDED, EMAIL_SENDER));
        ticketRepository.moveRequester(List.of(FOLDED), KEPT);

        // execution
        OptimisticLockingFailureException refused = assertThrows(OptimisticLockingFailureException.class,
                () -> ticketRepository.save(olderCopy));

        // verifications
        assertThat(refused.getMessage()).isNotBlank();
        assertThat(stored(olderCopy).getRequesterPerson().getProfileId()).isEqualTo(KEPT);
    }

    @Test
    void keepRemovedRequester_severalIds_nameAndPhoneBesideTheIdAndTheSource() {
        // setup
        Ticket byEmail = saved(KEPT, EMAIL_SENDER);
        Ticket underAnOlderId = saved(FOLDED, TECHNICIAN_PICK);
        Ticket other = saved(SOMEONE_ELSE, TECHNICIAN_PICK);

        // execution
        long kept = ticketRepository.keepRemovedRequester(List.of(KEPT, FOLDED), "Annie Lee", "+1 555 0100");

        // verifications
        assertThat(kept).isEqualTo(2);
        assertThat(stored(byEmail).getRequesterPerson()).isEqualTo(removed(KEPT, EMAIL_SENDER, "+1 555 0100"));
        assertThat(stored(underAnOlderId).getRequesterPerson())
                .isEqualTo(removed(FOLDED, TECHNICIAN_PICK, "+1 555 0100"));
        assertThat(stored(other).getRequesterPerson()).isEqualTo(RequesterPerson.of(SOMEONE_ELSE, TECHNICIAN_PICK));
    }

    @Test
    void keepRemovedRequester_noPhoneAndRunTwice_nameOnly() {
        // setup
        Ticket ticket = saved(KEPT, TECHNICIAN_PICK);
        Ticket before = stored(ticket);
        ticketRepository.keepRemovedRequester(List.of(KEPT), "Annie Lee", null);

        // execution
        ticketRepository.keepRemovedRequester(List.of(KEPT), "Annie Lee", null);

        // verifications
        assertThat(stored(ticket).getRequesterPerson()).isEqualTo(removed(KEPT, TECHNICIAN_PICK, null));
        assertThat(stored(ticket).getUpdatedAt()).isEqualTo(before.getUpdatedAt());
        assertThat(stored(ticket).getVersion()).isGreaterThan(before.getVersion());
    }

    @Test
    void keepRemovedRequester_phoneGoneSinceTheFirstTry_oldPhoneDropped() {
        // setup
        Ticket ticket = saved(KEPT, TECHNICIAN_PICK);
        ticketRepository.keepRemovedRequester(List.of(KEPT), "Annie Lee", "+1 555 0100");

        // execution
        ticketRepository.keepRemovedRequester(List.of(KEPT), "Annie Lee", null);

        // verifications
        assertThat(stored(ticket).getRequesterPerson()).isEqualTo(removed(KEPT, TECHNICIAN_PICK, null));
    }

    @Test
    void countByRequesters_severalIds_theirTicketsOnly() {
        // setup
        saved(FOLDED, EMAIL_SENDER);
        saved(FOLDED_EARLIER, TECHNICIAN_PICK);
        saved(SOMEONE_ELSE, TECHNICIAN_PICK);
        ticketOfAnotherTenant(FOLDED);

        // execution
        long count = ticketRepository.countByRequesters(List.of(FOLDED, FOLDED_EARLIER));

        // verifications
        assertThat(count).isEqualTo(2);
    }

    @Test
    void bulkWrites_noIds_nothingTouched() {
        // setup
        Ticket ticket = saved(KEPT, TECHNICIAN_PICK);
        Ticket withoutARequester = ticketRepository.save(ticket());

        // execution
        long moved = ticketRepository.moveRequester(List.of(), SOMEONE_ELSE);
        long kept = ticketRepository.keepRemovedRequester(List.of(), "Annie Lee", null);
        long count = ticketRepository.countByRequesters(List.of());

        // verifications
        assertThat(List.of(moved, kept, count)).containsOnly(0L);
        assertThat(stored(ticket).getRequesterPerson()).isEqualTo(RequesterPerson.of(KEPT, TECHNICIAN_PICK));
        assertThat(stored(withoutARequester).getRequesterPerson()).isNull();
    }

    @Test
    void bulkWrites_sameIdAtAnotherTenant_untouched() {
        // setup
        ticketOfAnotherTenant(FOLDED);
        saved(FOLDED, EMAIL_SENDER);

        // execution
        long moved = ticketRepository.moveRequester(List.of(FOLDED), KEPT);

        // verifications
        assertThat(moved).isEqualTo(1);
        Document untouched = mongoTemplate.getCollection("tickets").find(new Document("_id", OTHER_TENANT_TICKET)).first();
        assertThat(untouched).containsEntry("requesterPerson", new Document("profileId", FOLDED));
    }

    @Test
    void requesterFilter_manyTickets_readsThePartialIndex() {
        // setup
        ensureIndexes();
        Ticket wanted = saved(KEPT, TECHNICIAN_PICK);
        ticketRepository.save(ticket());
        TicketQueryFilter filter = TicketQueryFilter.builder().requesterIds(List.of(KEPT)).build();
        Query query = ticketRepository.buildTicketQuery(filter);
        Document criteria = new Document(query.getQueryObject()).append("tenantId", wanted.getTenantId());

        // execution
        Document plan = mongoTemplate.getCollection("tickets").find(criteria).explain();

        // verifications
        assertThat(plan.toJson()).contains(INDEX);
        assertThat(mongoTemplate.find(query, Ticket.class)).extracting(Ticket::getId).containsExactly(wanted.getId());
    }

    private Ticket saved(String profileId, RequesterSource source) {
        Ticket ticket = ticket();
        ticket.setRequesterPerson(RequesterPerson.of(profileId, source));
        return ticketRepository.save(ticket);
    }

    private Ticket ticket() {
        return Ticket.builder().tenantId("tenant-1").ticketNumber(nextNumber++).title("Printer offline").build();
    }

    private Ticket stored(Ticket ticket) {
        return ticketRepository.findById(ticket.getId()).orElseThrow();
    }

    private void ticketOfAnotherTenant(String profileId) {
        mongoTemplate.getCollection("tickets").insertOne(new Document("_id", OTHER_TENANT_TICKET)
                .append("tenantId", "tenant-2")
                .append("requesterPerson", new Document("profileId", profileId)));
    }

    private void ensureIndexes() {
        IndexOperations indexOperations = mongoTemplate.indexOps(Ticket.class);
        new MongoPersistentEntityIndexResolver(mongoTemplate.getConverter().getMappingContext())
                .resolveIndexFor(Ticket.class)
                .forEach(indexOperations::createIndex);
    }

    private static RequesterPerson removed(String profileId, RequesterSource source, String phone) {
        return RequesterPerson.builder().profileId(profileId).source(source).name("Annie Lee").phone(phone).build();
    }
}
