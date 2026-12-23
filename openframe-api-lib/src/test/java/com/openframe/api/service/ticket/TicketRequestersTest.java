package com.openframe.api.service.ticket;

import com.openframe.api.exception.ticket.TicketRequesterRefusedException;
import com.openframe.api.service.ticket.spi.TicketPeople;
import com.openframe.api.service.ticket.spi.TicketPerson;
import com.openframe.core.exception.ErrorCode;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketRequester;
import com.openframe.data.document.ticket.TicketRequesterMatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.openframe.data.document.ticket.RequesterSource.EMAIL_SENDER;
import static com.openframe.data.document.ticket.RequesterSource.TECHNICIAN_PICK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketRequestersTest {

    private static final String ANNIE = "profile-annie";
    private static final String ANNIE_FOLDED = "profile-annie-before-join";
    private static final String BOB = "profile-bob";
    private static final String CUSTOMER = "org-1";
    private static final String OTHER_CUSTOMER = "org-2";
    private static final String ACCOUNT_ID = "account-7";

    @Mock private ObjectProvider<TicketPeople> ticketPeopleProvider;
    @Mock private TicketPeople ticketPeople;

    @InjectMocks private TicketRequesters ticketRequesters;

    private Ticket ticket;

    @BeforeEach
    void setUp() {
        ticket = Ticket.builder().id("ticket-1").organizationId(CUSTOMER).build();
    }

    @Test
    void apply_personAtTheCustomer_setAsTechnicianPick() {
        // setup
        stubPeople();
        when(ticketPeople.byId(ANNIE)).thenReturn(Optional.of(person(ANNIE, CUSTOMER)));

        // execution
        ticketRequesters.apply(ticket, ANNIE, CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(RequesterPerson.of(ANNIE, TECHNICIAN_PICK));
    }

    @Test
    void apply_ticketWithoutCustomer_anyPersonAccepted() {
        // setup
        stubPeople();
        ticket.setOrganizationId(null);
        when(ticketPeople.byId(ANNIE)).thenReturn(Optional.of(person(ANNIE, OTHER_CUSTOMER)));

        // execution
        ticketRequesters.apply(ticket, ANNIE, null);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(RequesterPerson.of(ANNIE, TECHNICIAN_PICK));
    }

    @Test
    void apply_noRequesterSentSameCustomer_untouchedWithoutALookup() {
        // setup
        RequesterPerson stored = RequesterPerson.of(ANNIE, EMAIL_SENDER);
        ticket.setRequesterPerson(stored);

        // execution
        ticketRequesters.apply(ticket, null, CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(stored);
        verifyNoInteractions(ticketPeopleProvider);
    }

    @Test
    void apply_noPeopleBean_disabled() {
        // setup

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> ticketRequesters.apply(ticket, ANNIE, CUSTOMER));

        // verifications
        assertRefusal(refused, ErrorCode.TICKET_REQUESTER_DISABLED, HttpStatus.CONFLICT, "not turned on");
        assertThat(ticket.getRequesterPerson()).isNull();
    }

    @Test
    void apply_noPeopleBeanSamePersonSent_disabled() {
        // setup
        ticket.setRequesterPerson(RequesterPerson.of(ANNIE, TECHNICIAN_PICK));

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> ticketRequesters.apply(ticket, ANNIE, CUSTOMER));

        // verifications
        assertRefusal(refused, ErrorCode.TICKET_REQUESTER_DISABLED, HttpStatus.CONFLICT, "not turned on");
    }

    @Test
    void apply_unknownPerson_notFound() {
        // setup
        stubPeople();
        when(ticketPeople.byId(ANNIE)).thenReturn(Optional.empty());

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> ticketRequesters.apply(ticket, ANNIE, CUSTOMER));

        // verifications
        assertRefusal(refused, ErrorCode.TICKET_REQUESTER_NOT_FOUND, HttpStatus.NOT_FOUND, ANNIE);
    }

    @Test
    void apply_unlistedPersonOfAnotherCustomer_notEligibleComesFirst() {
        // setup
        stubPeople();
        TicketPerson deprovisioned = TicketPerson.builder().profileId(ANNIE).organizationIds(Set.of(OTHER_CUSTOMER)).build();
        when(ticketPeople.byId(ANNIE)).thenReturn(Optional.of(deprovisioned));

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> ticketRequesters.apply(ticket, ANNIE, CUSTOMER));

        // verifications
        assertRefusal(refused, ErrorCode.TICKET_REQUESTER_NOT_ELIGIBLE, HttpStatus.CONFLICT, "cannot be a requester");
    }

    @Test
    void apply_personOfAnotherCustomer_otherCustomerAndTheOldRequesterStays() {
        // setup
        stubPeople();
        RequesterPerson stored = RequesterPerson.of(BOB, EMAIL_SENDER);
        ticket.setRequesterPerson(stored);
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of());
        when(ticketPeople.byId(ANNIE)).thenReturn(Optional.of(person(ANNIE, OTHER_CUSTOMER)));

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> ticketRequesters.apply(ticket, ANNIE, CUSTOMER));

        // verifications
        assertRefusal(refused, ErrorCode.TICKET_REQUESTER_OTHER_CUSTOMER, HttpStatus.CONFLICT, "at this customer");
        assertThat(ticket.getRequesterPerson()).isEqualTo(stored);
    }

    @Test
    void apply_anotherPerson_replacesTheOneFromTheEmail() {
        // setup
        stubPeople();
        ticket.setRequesterPerson(RequesterPerson.of(BOB, EMAIL_SENDER));
        when(ticketPeople.followingFolds(anyCollection()))
                .thenReturn(Map.of(BOB, person(BOB, CUSTOMER), ANNIE, person(ANNIE, CUSTOMER)));
        when(ticketPeople.byId(ANNIE)).thenReturn(Optional.of(person(ANNIE, CUSTOMER)));

        // execution
        ticketRequesters.apply(ticket, ANNIE, CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(RequesterPerson.of(ANNIE, TECHNICIAN_PICK));
    }

    @Test
    void apply_anotherPersonOverARemovedContact_oldNameAndPhoneDropped() {
        // setup
        stubPeople();
        ticket.setRequesterPerson(removedContact());
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of(ANNIE, person(ANNIE, CUSTOMER)));
        when(ticketPeople.byId(ANNIE)).thenReturn(Optional.of(person(ANNIE, CUSTOMER)));

        // execution
        ticketRequesters.apply(ticket, ANNIE, CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(RequesterPerson.of(ANNIE, TECHNICIAN_PICK));
    }

    @Test
    void apply_samePersonSent_sourceKeptAndNotChecked() {
        // setup
        stubPeople();
        RequesterPerson stored = RequesterPerson.of(ANNIE, EMAIL_SENDER);
        ticket.setRequesterPerson(stored);

        // execution
        ticketRequesters.apply(ticket, ANNIE, CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(stored);
        verify(ticketPeople, never()).byId(ANNIE);
    }

    @ParameterizedTest
    @MethodSource("idsOfOnePersonAroundAJoin")
    void apply_samePersonUnderAFoldedId_requesterUntouched(String storedId, String sentId) {
        // setup
        stubPeople();
        RequesterPerson stored = RequesterPerson.of(storedId, EMAIL_SENDER);
        ticket.setRequesterPerson(stored);
        TicketPerson annie = person(ANNIE, CUSTOMER);
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of(ANNIE, annie, ANNIE_FOLDED, annie));

        // execution
        ticketRequesters.apply(ticket, sentId, CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(stored);
        verify(ticketPeople, never()).byId(sentId);
    }

    @ParameterizedTest
    @MethodSource("nothingOrTheSamePerson")
    void apply_newCustomerWithoutThePerson_cleared(String sentId) {
        // setup
        stubPeople();
        ticket.setRequesterPerson(RequesterPerson.of(ANNIE, TECHNICIAN_PICK));
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of(ANNIE, person(ANNIE, OTHER_CUSTOMER)));

        // execution
        ticketRequesters.apply(ticket, sentId, OTHER_CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
    }

    @Test
    void apply_firstCustomerWithoutThePerson_cleared() {
        // setup
        stubPeople();
        ticket.setRequesterPerson(RequesterPerson.of(ANNIE, TECHNICIAN_PICK));
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of(ANNIE, person(ANNIE, OTHER_CUSTOMER)));

        // execution
        ticketRequesters.apply(ticket, null, null);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
    }

    @Test
    void apply_noRequesterOnTheTicketNewCustomer_staysWithoutOne() {
        // execution
        ticketRequesters.apply(ticket, null, OTHER_CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
        verifyNoInteractions(ticketPeopleProvider);
    }

    @Test
    void apply_newCustomerWhereThePersonIsToo_kept() {
        // setup
        stubPeople();
        RequesterPerson stored = RequesterPerson.of(ANNIE, EMAIL_SENDER);
        ticket.setRequesterPerson(stored);
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of(ANNIE, person(ANNIE, CUSTOMER)));

        // execution
        ticketRequesters.apply(ticket, null, OTHER_CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(stored);
    }

    @Test
    void apply_newCustomerRemovedContact_kept() {
        // setup
        stubPeople();
        ticket.setRequesterPerson(removedContact());
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of());

        // execution
        ticketRequesters.apply(ticket, null, OTHER_CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(removedContact());
    }

    @Test
    void apply_newCustomerNoPeopleBean_kept() {
        // setup
        RequesterPerson stored = RequesterPerson.of(ANNIE, TECHNICIAN_PICK);
        ticket.setRequesterPerson(stored);

        // execution
        ticketRequesters.apply(ticket, null, OTHER_CUSTOMER);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(stored);
    }

    @Test
    void clear_requesterSet_removed() {
        // setup
        stubPeople();
        ticket.setRequesterPerson(removedContact());

        // execution
        ticketRequesters.clear(ticket);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
    }

    @Test
    void clear_noPeopleBean_disabledAndKept() {
        // setup
        RequesterPerson stored = RequesterPerson.of(ANNIE, TECHNICIAN_PICK);
        ticket.setRequesterPerson(stored);

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> ticketRequesters.clear(ticket));

        // verifications
        assertRefusal(refused, ErrorCode.TICKET_REQUESTER_DISABLED, HttpStatus.CONFLICT, "not turned on");
        assertThat(ticket.getRequesterPerson()).isEqualTo(stored);
    }

    @Test
    void requireAllowed_personOfAnotherCustomer_refused() {
        // setup
        stubPeople();
        when(ticketPeople.byId(ANNIE)).thenReturn(Optional.of(person(ANNIE, OTHER_CUSTOMER)));

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> ticketRequesters.requireAllowed(ANNIE, CUSTOMER));

        // verifications
        assertRefusal(refused, ErrorCode.TICKET_REQUESTER_OTHER_CUSTOMER, HttpStatus.CONFLICT, "at this customer");
    }

    @ParameterizedTest
    @CsvSource({
            "EMAIL,  EMAIL_SENDER",
            "ALIAS,  EMAIL_SENDER",
            "MANUAL, TECHNICIAN_PICK"
    })
    void fillFromEmail_listedPersonAtTheCustomer_setWithHowTheAccountWasFound(TicketRequesterMatch matchedBy,
                                                                             RequesterSource source) {
        // setup
        stubPeople();
        ticket.setRequester(accountMatchedBy(matchedBy));
        when(ticketPeople.byDirectoryAccount(ACCOUNT_ID)).thenReturn(Optional.of(person(ANNIE, CUSTOMER)));

        // execution
        ticketRequesters.fillFromEmail(ticket);

        // verifications
        assertThat(ticket.getRequesterPerson()).isEqualTo(RequesterPerson.of(ANNIE, source));
        assertThat(ticket.getRequester()).isEqualTo(accountMatchedBy(matchedBy));
    }

    @ParameterizedTest
    @MethodSource("peopleATechnicianCouldNotPick")
    void fillFromEmail_senderCouldNotBePicked_noPerson(Optional<TicketPerson> found) {
        // setup
        stubPeople();
        ticket.setRequester(matchedAccount());
        when(ticketPeople.byDirectoryAccount(ACCOUNT_ID)).thenReturn(found);

        // execution
        ticketRequesters.fillFromEmail(ticket);

        // verifications
        verify(ticketPeople).byDirectoryAccount(ACCOUNT_ID);
        assertThat(ticket.getRequesterPerson()).isNull();
    }

    @Test
    void fillFromEmail_lookupFails_noPersonAndNoError() {
        // setup
        stubPeople();
        ticket.setRequester(matchedAccount());
        when(ticketPeople.byDirectoryAccount(ACCOUNT_ID)).thenThrow(new IllegalStateException("store is down"));

        // execution
        ticketRequesters.fillFromEmail(ticket);

        // verifications
        verify(ticketPeople).byDirectoryAccount(ACCOUNT_ID);
        assertThat(ticket.getRequesterPerson()).isNull();
    }

    @Test
    void fillFromEmail_noMatchedAccount_noLookup() {
        // setup

        // execution
        ticketRequesters.fillFromEmail(ticket);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
        verifyNoInteractions(ticketPeopleProvider, ticketPeople);
    }

    @Test
    void fillFromEmail_noPeopleBean_noPerson() {
        // setup
        ticket.setRequester(matchedAccount());

        // execution
        ticketRequesters.fillFromEmail(ticket);

        // verifications
        assertThat(ticket.getRequesterPerson()).isNull();
    }

    private void stubPeople() {
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(ticketPeople);
    }

    private static void assertRefusal(TicketRequesterRefusedException refused, ErrorCode code, HttpStatus status,
                                      String words) {
        assertThat(refused.getErrorCode()).isEqualTo(code);
        assertThat(refused.getHttpStatus()).isEqualTo(status);
        assertThat(refused.getMessage()).contains(words);
    }

    private static TicketPerson person(String profileId, String organizationId) {
        return TicketPerson.builder().profileId(profileId).organizationIds(Set.of(organizationId)).listed(true).build();
    }

    private static RequesterPerson removedContact() {
        return RequesterPerson.builder().profileId(BOB).source(RequesterSource.TECHNICIAN_PICK).name("Bob Ray")
                .phone("+1 555 0100").build();
    }

    private static TicketRequester matchedAccount() {
        return accountMatchedBy(TicketRequesterMatch.EMAIL);
    }

    private static TicketRequester accountMatchedBy(TicketRequesterMatch matchedBy) {
        return TicketRequester.builder().accountId(ACCOUNT_ID).matchedBy(matchedBy)
                .matchedAddress("annie@example.com").build();
    }

    private static Stream<Arguments> idsOfOnePersonAroundAJoin() {
        return Stream.of(Arguments.of(ANNIE, ANNIE_FOLDED), Arguments.of(ANNIE_FOLDED, ANNIE));
    }

    private static Stream<String> nothingOrTheSamePerson() {
        return Stream.of(null, ANNIE);
    }

    private static Stream<Arguments> peopleATechnicianCouldNotPick() {
        TicketPerson unlisted = TicketPerson.builder().profileId(ANNIE).organizationIds(Set.of(CUSTOMER)).build();
        return Stream.of(
                Arguments.of(Optional.empty()),
                Arguments.of(Optional.of(unlisted)),
                Arguments.of(Optional.of(person(ANNIE, OTHER_CUSTOMER))));
    }
}
