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

    @Test
    void requesterProfileId_ticketWithARequester_isTheirProfile() {
        // setup
        RequesterPerson requester = RequesterPerson.of("profile-1", RequesterSource.EMAIL_SENDER);
        Ticket ticket = Ticket.builder().requesterPerson(requester).build();

        // execution
        String profileId = ticket.requesterProfileId();

        // verifications
        assertThat(profileId).isEqualTo("profile-1");
    }

    @Test
    void requesterProfileId_ticketWithoutARequester_isNull() {
        // execution
        String profileId = new Ticket().requesterProfileId();

        // verifications
        assertThat(profileId).isNull();
    }
}
