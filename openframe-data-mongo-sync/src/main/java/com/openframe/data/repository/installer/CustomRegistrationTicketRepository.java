package com.openframe.data.repository.installer;

import java.time.Instant;

public interface CustomRegistrationTicketRepository {

    boolean use(String ticketId, Instant now);

    void giveBack(String ticketId);
}
