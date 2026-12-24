package com.openframe.data.document.ticket;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

import static org.assertj.core.api.Assertions.assertThat;

class ClientTicketOwnerSignInMissingTest {

    private static final String MACHINE = "machine-1";
    private static final String CUSTOMER = "org-1";
    private static final String FIELD = "signInMissing";

    private final MappingMongoConverter converter =
            new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, new MongoMappingContext());

    @Test
    void signInMissing_ownerWithoutTheMark_absentInTheDocument() {
        // setup
        ClientTicketOwner owner = new ClientTicketOwner(MACHINE, CUSTOMER);
        Document stored = new Document();

        // execution
        converter.write(owner, stored);

        // verifications
        assertThat(owner.getSignInMissing()).isNull();
        assertThat(stored).containsEntry("machineId", MACHINE).doesNotContainKey(FIELD);
    }

    @Test
    void signInMissing_markedOwner_storedAndReadBack() {
        // setup
        ClientTicketOwner owner = new ClientTicketOwner(MACHINE, CUSTOMER);
        owner.setSignInMissing(true);
        Document stored = new Document();

        // execution
        converter.write(owner, stored);
        ClientTicketOwner readBack = converter.read(ClientTicketOwner.class, stored);

        // verifications
        assertThat(stored).containsEntry(FIELD, true);
        assertThat(readBack).isEqualTo(owner);
    }
}
