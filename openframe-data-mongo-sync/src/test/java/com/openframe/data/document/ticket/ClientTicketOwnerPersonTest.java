package com.openframe.data.document.ticket;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClientTicketOwnerPersonTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String CUSTOMER = "org-b";
    private static final String PERSON_ID = "profile-1";

    @Test
    void newOwner_deviceCustomerAndPerson_clientOwnerThatStoresAllThree() {
        // setup
        String personId = PERSON_ID;

        // execution
        ClientTicketOwner owner = new ClientTicketOwner(MACHINE_ID, CUSTOMER, personId);

        // verifications
        assertThat(owner)
                .extracting(ClientTicketOwner::getType, ClientTicketOwner::getMachineId,
                        ClientTicketOwner::getOrganizationId, ClientTicketOwner::getPersonId)
                .containsExactly(TicketOwnerType.CLIENT, MACHINE_ID, CUSTOMER, PERSON_ID);
    }

    @Test
    void newOwner_deviceAndCustomerOnly_noPersonStored() {
        // setup
        String machineId = MACHINE_ID;

        // execution
        ClientTicketOwner owner = new ClientTicketOwner(machineId, CUSTOMER);

        // verifications
        assertThat(owner.getPersonId()).isNull();
    }

    @Test
    void toString_ownerThatStoresAPerson_personNotShown() {
        // setup
        ClientTicketOwner owner = new ClientTicketOwner(MACHINE_ID, CUSTOMER, PERSON_ID);

        // execution
        String text = owner.toString();

        // verifications
        assertThat(text).contains(MACHINE_ID).doesNotContain(PERSON_ID);
    }

    @Test
    void toString_ticketOfAPerson_personNotShown() {
        // setup
        ClientTicketOwner owner = new ClientTicketOwner(MACHINE_ID, CUSTOMER, PERSON_ID);
        Ticket ticket = Ticket.builder().title("Printer offline").owner(owner).build();

        // execution
        String text = ticket.toString();

        // verifications
        assertThat(text).contains(MACHINE_ID).doesNotContain(PERSON_ID);
    }
}
