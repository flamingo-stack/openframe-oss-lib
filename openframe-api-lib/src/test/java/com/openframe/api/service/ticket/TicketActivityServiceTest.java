package com.openframe.api.service.ticket;

import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.repository.ticket.TicketRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketActivityServiceTest {

    private static final String TICKET_ID = "ticket-1";

    @Mock private TicketRepository ticketRepository;
    @InjectMocks private TicketActivityService service;

    @Test
    void recordActivity_stamped_returnsUpdatedTicket() {
        Ticket ticket = new Ticket();
        when(ticketRepository.updateLastActivityAt(eq(TICKET_ID), any(Instant.class)))
                .thenReturn(Optional.of(ticket));

        assertThat(service.recordActivity(TICKET_ID)).containsSame(ticket);
    }

    @Test
    void recordActivity_repositoryThrows_returnsEmpty() {
        when(ticketRepository.updateLastActivityAt(eq(TICKET_ID), any(Instant.class)))
                .thenThrow(new IllegalStateException("mongo down"));

        assertThat(service.recordActivity(TICKET_ID)).isEmpty();
    }
}
