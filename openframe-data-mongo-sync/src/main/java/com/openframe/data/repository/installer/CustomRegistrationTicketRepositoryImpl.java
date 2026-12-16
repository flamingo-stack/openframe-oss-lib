package com.openframe.data.repository.installer;

import com.openframe.data.document.installer.RegistrationTicket;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.Instant;

@RequiredArgsConstructor
public class CustomRegistrationTicketRepositoryImpl implements CustomRegistrationTicketRepository {

    private static final String ID = "_id";
    private static final String USED_AT = "usedAt";
    private static final String EXPIRES_AT = "expiresAt";

    private final MongoTemplate mongoTemplate;

    @Override
    public boolean use(String ticketId, Instant now) {
        Query unusedAndValid = Query.query(Criteria.where(ID).is(ticketId)
                .and(USED_AT).is(null)
                .and(EXPIRES_AT).gt(now));
        Update markUsed = new Update().set(USED_AT, now);
        return mongoTemplate.updateFirst(unusedAndValid, markUsed, RegistrationTicket.class).getModifiedCount() == 1;
    }

    @Override
    public void giveBack(String ticketId) {
        Query byId = Query.query(Criteria.where(ID).is(ticketId));
        mongoTemplate.updateFirst(byId, new Update().unset(USED_AT), RegistrationTicket.class);
    }
}
