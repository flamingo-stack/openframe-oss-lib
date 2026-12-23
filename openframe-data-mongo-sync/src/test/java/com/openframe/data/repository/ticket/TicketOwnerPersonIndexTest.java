package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.Ticket;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class TicketOwnerPersonIndexTest {

    private static final String INDEX = "tenant_owner_person";
    private static final Document TENANT_THEN_OWNER_PERSON = Document.parse("{'tenantId': 1, 'owner.personId': 1}");
    private static final Document ONLY_TICKETS_THAT_STORE_A_PERSON =
            Document.parse("{'owner.personId': {'$exists': true}}");

    @Test
    void ticketIndexes_ownerPerson_partialIndexByTenantAndStoredPerson() {
        // setup
        CompoundIndex[] declared = Ticket.class.getAnnotation(CompoundIndexes.class).value();

        // execution
        List<CompoundIndex> ownerPersonIndexes = Arrays.stream(declared)
                .filter(index -> index.name().equals(INDEX))
                .toList();

        // verifications
        assertThat(ownerPersonIndexes)
                .extracting(index -> Document.parse(index.def()), index -> Document.parse(index.partialFilter()),
                        CompoundIndex::unique)
                .containsExactly(tuple(TENANT_THEN_OWNER_PERSON, ONLY_TICKETS_THAT_STORE_A_PERSON, false));
    }
}
