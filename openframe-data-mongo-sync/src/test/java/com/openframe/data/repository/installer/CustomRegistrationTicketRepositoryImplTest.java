package com.openframe.data.repository.installer;

import com.mongodb.client.result.UpdateResult;
import com.openframe.data.document.installer.RegistrationTicket;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomRegistrationTicketRepositoryImplTest {

    private static final String TICKET_ID = "ticket-1";
    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");

    @Mock
    private MongoTemplate mongoTemplate;

    @Captor
    private ArgumentCaptor<Query> queryCaptor;
    @Captor
    private ArgumentCaptor<UpdateDefinition> updateCaptor;

    @InjectMocks
    private CustomRegistrationTicketRepositoryImpl repository;

    @Test
    void use_oneTicketModified_returnsTrue() {
        // setup
        stubUpdate(UpdateResult.acknowledged(1, 1L, null));

        // execution
        boolean used = repository.use(TICKET_ID, NOW);

        // verifications
        assertThat(used).isTrue();
    }

    @Test
    void use_noTicketMatched_returnsFalse() {
        // setup
        stubUpdate(UpdateResult.acknowledged(0, 0L, null));

        // execution
        boolean used = repository.use(TICKET_ID, NOW);

        // verifications
        assertThat(used).isFalse();
    }

    @Test
    void use_ticketId_matchesOnlyThatTicketWhileUnusedAndUnexpired() {
        // setup
        stubUpdate(UpdateResult.acknowledged(1, 1L, null));

        // execution
        repository.use(TICKET_ID, NOW);

        // verifications
        verify(mongoTemplate).updateFirst(queryCaptor.capture(), any(UpdateDefinition.class), eq(RegistrationTicket.class));
        assertThat(queryCaptor.getValue().getQueryObject())
                .isEqualTo(new Document("_id", TICKET_ID)
                        .append("usedAt", null)
                        .append("expiresAt", new Document("$gt", NOW)));
    }

    @Test
    void use_ticketId_setsOnlyUsedAtToTheGivenTime() {
        // setup
        stubUpdate(UpdateResult.acknowledged(1, 1L, null));

        // execution
        repository.use(TICKET_ID, NOW);

        // verifications
        verify(mongoTemplate).updateFirst(any(Query.class), updateCaptor.capture(), eq(RegistrationTicket.class));
        assertThat(updateCaptor.getValue().getUpdateObject())
                .isEqualTo(new Document("$set", new Document("usedAt", NOW)));
    }

    @Test
    void giveBack_ticketId_clearsUsedAtOfThatTicket() {
        // setup
        stubUpdate(UpdateResult.acknowledged(1, 1L, null));

        // execution
        repository.giveBack(TICKET_ID);

        // verifications
        verify(mongoTemplate).updateFirst(queryCaptor.capture(), updateCaptor.capture(), eq(RegistrationTicket.class));
        assertThat(queryCaptor.getValue().getQueryObject()).isEqualTo(new Document("_id", TICKET_ID));
        assertThat(updateCaptor.getValue().getUpdateObject())
                .isEqualTo(new Document("$unset", new Document("usedAt", 1)));
    }

    private void stubUpdate(UpdateResult result) {
        when(mongoTemplate.updateFirst(any(Query.class), any(UpdateDefinition.class), eq(RegistrationTicket.class)))
                .thenReturn(result);
    }
}
