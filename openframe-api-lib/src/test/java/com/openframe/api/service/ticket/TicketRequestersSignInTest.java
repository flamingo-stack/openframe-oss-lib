package com.openframe.api.service.ticket;

import com.openframe.api.logs.CapturedLogs;
import com.openframe.api.service.ticket.spi.TicketPeople;
import com.openframe.api.service.ticket.spi.TicketPerson;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import com.openframe.data.document.ticket.Ticket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketRequestersSignInTest {

    private static final String PERSON_ID = "profile-annie";
    private static final String CUSTOMER = "org-1";
    private static final String OTHER_CUSTOMER = "org-2";

    @Mock private ObjectProvider<TicketPeople> ticketPeopleProvider;
    @Mock private TicketPeople ticketPeople;

    @InjectMocks private TicketRequesters ticketRequesters;

    private final CapturedLogs logs = CapturedLogs.of(TicketRequesters.class);

    @AfterEach
    void tearDown() {
        logs.close();
    }

    @Test
    void fillFromSignIn_listedPersonAtTheTicketsCustomer_requesterIsThatPersonWithTheSignInSource() {
        // setup
        Ticket ticket = Ticket.builder().organizationId(CUSTOMER).build();
        TicketPerson annie = person(true, Set.of(CUSTOMER));
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(ticketPeople);
        when(ticketPeople.byId(PERSON_ID)).thenReturn(Optional.of(annie));

        // execution
        ticketRequesters.fillFromSignIn(ticket, PERSON_ID);

        // verifications
        assertThat(ticket.getRequesterPerson())
                .isEqualTo(RequesterPerson.of(PERSON_ID, RequesterSource.FAE_SIGN_IN));
    }

    @Test
    void fillFromSignIn_ticketOfADeviceWithoutACustomer_requesterIsThatPerson() {
        // setup
        Ticket ticket = Ticket.builder().build();
        TicketPerson annie = person(true, Set.of(CUSTOMER));
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(ticketPeople);
        when(ticketPeople.byId(PERSON_ID)).thenReturn(Optional.of(annie));

        // execution
        ticketRequesters.fillFromSignIn(ticket, PERSON_ID);

        // verifications
        assertThat(ticket.getRequesterPerson())
                .isEqualTo(RequesterPerson.of(PERSON_ID, RequesterSource.FAE_SIGN_IN));
    }

    @Test
    void fillFromSignIn_personWhoseDirectoryIsGone_requesterIsThatPersonWithTheSignInSource() {
        // setup
        Ticket ticket = Ticket.builder().organizationId(CUSTOMER).build();
        TicketPerson annie = person(false, Set.of(CUSTOMER));
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(ticketPeople);
        when(ticketPeople.byId(PERSON_ID)).thenReturn(Optional.of(annie));

        // execution
        ticketRequesters.fillFromSignIn(ticket, PERSON_ID);

        // verifications
        assertThat(ticket.getRequesterPerson())
                .isEqualTo(RequesterPerson.of(PERSON_ID, RequesterSource.FAE_SIGN_IN));
    }

    @Test
    void fillFromSignIn_personOfAnotherCustomer_requesterStaysEmpty() {
        // setup
        Ticket ticket = Ticket.builder().organizationId(CUSTOMER).build();
        TicketPerson elsewhere = person(true, Set.of(OTHER_CUSTOMER));
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(ticketPeople);
        when(ticketPeople.byId(PERSON_ID)).thenReturn(Optional.of(elsewhere));

        // execution
        ticketRequesters.fillFromSignIn(ticket, PERSON_ID);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
    }

    @Test
    void fillFromSignIn_personUnknownToTheDirectory_requesterStaysEmpty() {
        // setup
        Ticket ticket = Ticket.builder().organizationId(CUSTOMER).build();
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(ticketPeople);
        when(ticketPeople.byId(PERSON_ID)).thenReturn(Optional.empty());

        // execution
        ticketRequesters.fillFromSignIn(ticket, PERSON_ID);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
    }

    @Test
    void fillFromSignIn_noPeopleInThisService_requesterStaysEmptyAndNothingRefused() {
        // setup
        Ticket ticket = Ticket.builder().organizationId(CUSTOMER).build();
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(null);

        // execution
        ticketRequesters.fillFromSignIn(ticket, PERSON_ID);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
    }

    @ParameterizedTest
    @NullAndEmptySource
    void fillFromSignIn_nobodySignedIn_nothingReadAndRequesterStaysEmpty(String noPerson) {
        // setup
        Ticket ticket = Ticket.builder().organizationId(CUSTOMER).build();

        // execution
        ticketRequesters.fillFromSignIn(ticket, noPerson);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
        verifyNoInteractions(ticketPeopleProvider, ticketPeople);
    }

    @Test
    void fillFromSignIn_personCannotBeRead_ticketGoesOnWithoutARequesterAndOneErrorWithoutThePerson() {
        // setup
        Ticket ticket = Ticket.builder().organizationId(CUSTOMER).build();
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(ticketPeople);
        when(ticketPeople.byId(PERSON_ID)).thenThrow(new IllegalStateException("the directory is down"));

        // execution
        ticketRequesters.fillFromSignIn(ticket, PERSON_ID);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
        assertThat(logs.errors()).hasSize(1);
        assertThat(logs.aboveDebug()).noneMatch(line -> line.contains(PERSON_ID));
    }

    @Test
    void fillFromSignIn_requesterSet_personNotLoggedAboveDebug() {
        // setup
        Ticket ticket = Ticket.builder().organizationId(CUSTOMER).build();
        TicketPerson annie = person(true, Set.of(CUSTOMER));
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(ticketPeople);
        when(ticketPeople.byId(PERSON_ID)).thenReturn(Optional.of(annie));

        // execution
        ticketRequesters.fillFromSignIn(ticket, PERSON_ID);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNotNull();
        assertThat(logs.aboveDebug()).noneMatch(line -> line.contains(PERSON_ID));
    }

    private static TicketPerson person(boolean listed, Set<String> customers) {
        return TicketPerson.builder().profileId(PERSON_ID).listed(listed).organizationIds(customers).build();
    }
}
