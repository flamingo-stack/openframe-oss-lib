package com.openframe.data.document.ticket;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TicketTest {

    @Test
    void builder_typeNotSet_supportRequest() {
        // setup
        Ticket.TicketBuilder withoutType = Ticket.builder().title("Printer offline");
        Ticket.TicketBuilder withType = Ticket.builder().title("Firewall off").type(TicketType.INCIDENT);

        // execution
        Ticket supportRequest = withoutType.build();
        Ticket incident = withType.build();

        // verifications
        assertThat(supportRequest.getType()).isEqualTo(TicketType.SUPPORT_REQUEST);
        assertThat(incident.getType()).isEqualTo(TicketType.INCIDENT);
    }

    @Test
    void newTicket_typeNotSet_supportRequest() {
        // execution
        Ticket ticket = new Ticket();

        // verifications
        assertThat(ticket.getType()).isEqualTo(TicketType.SUPPORT_REQUEST);
    }
}
