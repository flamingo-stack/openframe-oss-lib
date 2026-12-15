package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.SystemTicketCommand;
import com.openframe.data.document.ticket.SystemTicketOwner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SystemTicketFieldsTest {

    private static final String TICKET_ID = "ticket-1";
    private static final String TITLE = "Firewall off";
    private static final int TICKET_NUMBER = 7;

    @Test
    void newTicket_commandWithIncidentType_ticketIsIncident() {
        // setup
        SystemTicketCommand command = SystemTicketCommand.builder()
                .id(TICKET_ID)
                .creationSource(TicketCreationSource.INCIDENT_RULE)
                .owner(new SystemTicketOwner())
                .title(TITLE)
                .type(TicketType.INCIDENT)
                .build();

        // execution
        Ticket ticket = SystemTicketFields.newTicket(command, TICKET_NUMBER);

        // verifications
        assertThat(ticket.getType()).isEqualTo(TicketType.INCIDENT);
        assertThat(ticket.getCreationSource()).isEqualTo(TicketCreationSource.INCIDENT_RULE);
        assertThat(ticket.getId()).isEqualTo(TICKET_ID);
        assertThat(ticket.getTicketNumber()).isEqualTo(TICKET_NUMBER);
        assertThat(ticket.getTitle()).isEqualTo(TITLE);
    }

    @Test
    void newTicket_commandWithoutType_ticketIsSupportRequest() {
        // setup
        SystemTicketCommand withoutType = SystemTicketCommand.builder()
                .creationSource(TicketCreationSource.EMAIL)
                .title("Printer offline")
                .build();
        SystemTicketCommand withType = SystemTicketCommand.builder()
                .creationSource(TicketCreationSource.INCIDENT_RULE)
                .title(TITLE)
                .type(TicketType.INCIDENT)
                .build();

        // execution
        Ticket supportRequest = SystemTicketFields.newTicket(withoutType, TICKET_NUMBER);
        Ticket incident = SystemTicketFields.newTicket(withType, TICKET_NUMBER);

        // verifications
        assertThat(withoutType.getType()).isEqualTo(TicketType.SUPPORT_REQUEST);
        assertThat(supportRequest.getType()).isEqualTo(TicketType.SUPPORT_REQUEST);
        assertThat(incident.getType()).isEqualTo(TicketType.INCIDENT);
    }
}
