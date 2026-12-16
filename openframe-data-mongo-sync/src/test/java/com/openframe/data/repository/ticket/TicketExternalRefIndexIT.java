package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketExternalRef;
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
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.IndexResolver;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Builds the indexes from Ticket's own annotations, so the test fails if the declared index is wrong or missing.
@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketExternalRefIndexIT extends BaseMongoIntegrationTest {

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
    }

    @Test
    void uniqueIndex_sameRefSameTenant_rejected() {
        save("tenant-1", ref("halo", "48213"));

        assertThatThrownBy(() -> save("tenant-1", ref("halo", "48213")))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void uniqueIndex_sameRefDifferentTenant_allowed() {
        save("tenant-1", ref("halo", "48213"));
        save("tenant-2", ref("halo", "48213"));

        assertThat(mongoTemplate.count(new Query(), Ticket.class))
                .isEqualTo(2);
    }

    @Test
    void uniqueIndex_sameIdOtherSystem_allowed() {
        save("tenant-1", ref("halo", "48213"));
        save("tenant-1", ref("connectwise", "48213"));

        assertThat(mongoTemplate.count(new Query(), Ticket.class))
                .isEqualTo(2);
    }

    @Test
    void uniqueIndex_ticketsWithoutRef_allowed() {
        save("tenant-1", null);
        save("tenant-1", null);

        assertThat(mongoTemplate.count(new Query(), Ticket.class))
                .isEqualTo(2);
    }

    @Test
    void uniqueIndex_explicitNullRef_notIndexed() {
        save("tenant-1", null);
        save("tenant-1", null);

        mongoTemplate.updateMulti(new Query(Criteria.where("tenantId").is("tenant-1")),
                new Update().set("externalRef", null), Ticket.class);

        assertThat(mongoTemplate.count(new Query(Criteria.where("externalRef").is(null)), Ticket.class))
                .isEqualTo(2);
    }

    private void save(String tenantId, TicketExternalRef externalRef) {
        mongoTemplate.save(Ticket.builder()
                .tenantId(tenantId)
                .ticketNumber(++ticketNumber)
                .title("Printer")
                .externalRef(externalRef)
                .build());
    }

    private static TicketExternalRef ref(String system, String externalId) {
        return new TicketExternalRef(system, externalId, null);
    }
}
