package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = TicketNoteRepositoryPageIT.NotesOnly.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketNoteRepositoryPageIT extends BaseMongoIntegrationTest {

    private static final String TICKET_ID = "ticket-1";
    private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-01T10:05:00Z");
    private static final Sort OLDEST_FIRST = Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"));

    @Autowired
    private TicketNoteRepository repository;
    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(TicketNote.class);
    }

    @Test
    void findByTicketId_limit_oldestFirstUpToTheLimit() {
        String a = save(TICKET_ID, T1);
        String b = save(TICKET_ID, T2);
        save(TICKET_ID, T2.plusSeconds(60));

        List<TicketNote> page = repository.findByTicketId(TICKET_ID, OLDEST_FIRST, Limit.of(2));

        assertThat(page).extracting(TicketNote::getId).containsExactly(a, b);
    }

    @Test
    void findByTicketIdAfter_sameTimestamp_strictlyAfterByIdThenLaterOnes() {
        String a = save(TICKET_ID, T1);
        String b = save(TICKET_ID, T1);
        String c = save(TICKET_ID, T2);

        List<TicketNote> page = repository.findByTicketIdAfter(TICKET_ID, T1, a, OLDEST_FIRST, Limit.of(10));

        assertThat(page).extracting(TicketNote::getId).containsExactly(b, c);
    }

    @Test
    void findByTicketIdAfter_positionOfAnotherCollection_notesAfterItsTime() {
        String before = save(TICKET_ID, T1);
        String after = save(TICKET_ID, T2);
        String messageId = new ObjectId().toHexString();

        List<TicketNote> page = repository.findByTicketIdAfter(TICKET_ID, T1.plusSeconds(1), messageId, OLDEST_FIRST, Limit.of(10));

        assertThat(page).extracting(TicketNote::getId).containsExactly(after).doesNotContain(before);
    }

    @Test
    void findByTicketIdAfter_otherTicket_notReturned() {
        save("ticket-2", T2);

        List<TicketNote> page = repository.findByTicketIdAfter(TICKET_ID, T1, new ObjectId().toHexString(), OLDEST_FIRST, Limit.of(10));

        assertThat(page).isEmpty();
    }

    private String save(String ticketId, Instant createdAt) {
        TicketNote note = TicketNote.builder().id(new ObjectId().toHexString()).ticketId(ticketId)
                .content("note").authorId("user-1").createdAt(createdAt).build();
        return mongoTemplate.save(note).getId();
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMongoRepositories(basePackageClasses = TicketNoteRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = TicketNoteRepository.class))
    static class NotesOnly {
    }
}
