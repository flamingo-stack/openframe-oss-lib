package com.openframe.data.repository.ticket;

import com.openframe.data.document.ticket.TicketNote;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface TicketNoteRepository extends MongoRepository<TicketNote, String> {

    List<TicketNote> findByTicketId(String ticketId);

    List<TicketNote> findByTicketId(String ticketId, Sort sort);

    List<TicketNote> findByTicketId(String ticketId, Sort sort, Limit limit);

    /** Notes strictly after a (createdAt, id) position. */
    @Query("{ 'ticketId': ?0, '$or': [ { 'createdAt': { '$gt': ?1 } }, { 'createdAt': ?1, '_id': { '$gt': ?2 } } ] }")
    List<TicketNote> findByTicketIdAfter(String ticketId, Instant createdAt, String id, Sort sort, Limit limit);

    List<TicketNote> findByTicketIdIn(List<String> ticketIds);

    void deleteByTicketId(String ticketId);

    // primary on purpose: a retried email resume must see the note its failed attempt saved a moment ago
    @ReadPreference("primary")
    @Query(value = "{ '_id': ?0 }", exists = true)
    boolean existsByIdFromPrimary(String noteId);
}
