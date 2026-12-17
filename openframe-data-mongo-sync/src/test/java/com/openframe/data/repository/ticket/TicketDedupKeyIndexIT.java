package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.IndexResolver;
import org.springframework.data.mongodb.core.query.Query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Builds the indexes from Ticket's own annotations: at most one open ticket per tenant holds a dedup key.
@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketDedupKeyIndexIT extends BaseMongoIntegrationTest {

    private static final String KEY = "s1:alert-7";

    @Autowired
    private MongoTemplate mongoTemplate;

    private int ticketNumber;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(Ticket.class);
        IndexOperations indexes = mongoTemplate.indexOps(Ticket.class);
        IndexResolver.create(mongoTemplate.getConverter().getMappingContext())
                .resolveIndexFor(Ticket.class)
                .forEach(indexes::createIndex);
        // Without the index every "allowed" case below would pass trivially.
        assertThat(indexes.getIndexInfo()).extracting(IndexInfo::getName).contains("tenant_open_dedup_key");
    }

    @Test
    void twoOpenTicketsWithTheKeyInOneTenant_rejected() {
        save("tenant-1", KEY, true, TicketStatusKind.CUSTOM);

        assertThatThrownBy(() -> save("tenant-1", KEY, true, TicketStatusKind.TECH_REQUIRED))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void sameKeyInAnotherTenant_allowed() {
        save("tenant-1", KEY, true, TicketStatusKind.CUSTOM);
        save("tenant-2", KEY, true, TicketStatusKind.CUSTOM);

        assertThat(mongoTemplate.count(new Query(), Ticket.class)).isEqualTo(2);
    }

    @Test
    void ticketsWithoutAKey_notIndexed() {
        save("tenant-1", null, null, TicketStatusKind.CUSTOM);
        save("tenant-1", null, null, TicketStatusKind.CUSTOM);

        assertThat(mongoTemplate.count(new Query(), Ticket.class)).isEqualTo(2);
    }

    @Test
    void resolvedAndArchivedTicketsWithTheKey_doNotBlockANewOpenOne() {
        save("tenant-1", KEY, true, TicketStatusKind.RESOLVED);
        save("tenant-1", KEY, true, TicketStatusKind.ARCHIVED);
        save("tenant-1", KEY, true, TicketStatusKind.AI_ASSISTANCE);

        assertThat(mongoTemplate.count(new Query(), Ticket.class)).isEqualTo(3);
    }

    // A reopened ticket that found its key taken stays open next to the ticket holding it.
    @Test
    void openTicketWithAnInactiveKey_allowedNextToTheHolder() {
        save("tenant-1", KEY, true, TicketStatusKind.CUSTOM);
        save("tenant-1", KEY, false, TicketStatusKind.TECH_REQUIRED);

        assertThat(mongoTemplate.count(new Query(), Ticket.class)).isEqualTo(2);
    }

    private void save(String tenantId, String dedupKey, Boolean active, TicketStatusKind kind) {
        mongoTemplate.save(Ticket.builder()
                .tenantId(tenantId)
                .ticketNumber(++ticketNumber)
                .title("Disk failing")
                .statusKind(kind)
                .dedupKey(dedupKey)
                .dedupKeyActive(active)
                .build());
    }
}
