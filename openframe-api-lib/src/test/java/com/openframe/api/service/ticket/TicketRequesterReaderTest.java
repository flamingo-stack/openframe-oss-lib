package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.ShownRequester;
import com.openframe.api.service.ticket.spi.TicketPeople;
import com.openframe.api.service.ticket.spi.TicketPerson;
import com.openframe.api.service.ticket.spi.TicketPersonPhone;
import com.openframe.api.service.ticket.spi.TicketPersonPhoneType;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static com.openframe.data.document.ticket.RequesterSource.EMAIL_SENDER;
import static com.openframe.data.document.ticket.RequesterSource.TECHNICIAN_PICK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketRequesterReaderTest {

    private static final String ANNIE = "profile-annie";
    private static final String ANNIE_FOLDED = "profile-annie-before-join";
    private static final String BOB = "profile-bob";
    private static final String NAME = "Annie Lee";
    private static final String TITLE = "Accountant";
    private static final String ADDRESS = "annie@example.com";
    private static final String PHONE = "+1 555 0100";

    @Mock private ObjectProvider<TicketPeople> ticketPeopleProvider;
    @Mock private TicketPeople ticketPeople;
    @Captor private ArgumentCaptor<Collection<String>> idsCaptor;

    @InjectMocks private TicketRequesterReader reader;

    @Test
    void shown_currentPerson_everyFieldAsItIsNow() {
        // setup
        stubPeople();
        RequesterPerson requester = RequesterPerson.of(ANNIE, EMAIL_SENDER);
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of(ANNIE, annie()));

        // execution
        Map<RequesterPerson, ShownRequester> shown = reader.shown(List.of(requester));

        // verifications
        assertThat(shown).containsOnlyKeys(requester);
        assertThat(shown.get(requester))
                .extracting(ShownRequester::getProfileId, ShownRequester::getDisplayName, ShownRequester::getJobTitle,
                        ShownRequester::getEmail, ShownRequester::getPhones, ShownRequester::getSource)
                .containsExactly(ANNIE, NAME, TITLE, ADDRESS,
                        List.of(new TicketPersonPhone(PHONE, TicketPersonPhoneType.MOBILE)), EMAIL_SENDER);
    }

    @Test
    void shown_foldedPerson_keptPersonUnderTheKeptId() {
        // setup
        stubPeople();
        RequesterPerson requester = RequesterPerson.of(ANNIE_FOLDED, TECHNICIAN_PICK);
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of(ANNIE_FOLDED, annie()));

        // execution
        Map<RequesterPerson, ShownRequester> shown = reader.shown(List.of(requester));

        // verifications
        assertThat(shown.values()).extracting(ShownRequester::getProfileId, ShownRequester::getDisplayName)
                .containsExactly(tuple(ANNIE, NAME));
    }

    @Test
    void shown_removedContact_storedNameAndPhoneWithoutAnId() {
        // setup
        stubPeople();
        RequesterPerson requester = removed("Bob Ray", PHONE);
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of());

        // execution
        Map<RequesterPerson, ShownRequester> shown = reader.shown(List.of(requester));

        // verifications
        assertThat(shown).containsOnlyKeys(requester);
        assertThat(shown.get(requester))
                .extracting(ShownRequester::getProfileId, ShownRequester::getDisplayName, ShownRequester::getJobTitle,
                        ShownRequester::getEmail, ShownRequester::getPhones, ShownRequester::getSource)
                .containsExactly(null, "Bob Ray", null, null, List.of(new TicketPersonPhone(PHONE, null)),
                        TECHNICIAN_PICK);
    }

    @Test
    void shown_removedContactWithoutAPhone_noPhones() {
        // setup
        stubPeople();
        RequesterPerson requester = removed("Bob Ray", null);
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of());

        // execution
        Map<RequesterPerson, ShownRequester> shown = reader.shown(List.of(requester));

        // verifications
        assertThat(shown).containsOnlyKeys(requester);
        assertThat(shown.get(requester).getPhones()).isEmpty();
    }

    @Test
    void shown_idFindsNobodyAndNoStoredName_leftOut() {
        // setup
        stubPeople();
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of());

        // execution
        Map<RequesterPerson, ShownRequester> shown = reader.shown(List.of(RequesterPerson.of(BOB, TECHNICIAN_PICK)));

        // verifications
        verify(ticketPeople).followingFolds(anyCollection());
        assertThat(shown).isEmpty();
    }

    @Test
    void shown_onePersonOnManyTickets_oneLookupWithEachIdOnce() {
        // setup
        stubPeople();
        RequesterPerson byEmail = RequesterPerson.of(ANNIE, EMAIL_SENDER);
        RequesterPerson picked = RequesterPerson.of(ANNIE, TECHNICIAN_PICK);
        RequesterPerson bob = removed("Bob Ray", PHONE);
        when(ticketPeople.followingFolds(anyCollection())).thenReturn(Map.of(ANNIE, annie()));

        // execution
        Map<RequesterPerson, ShownRequester> shown = reader.shown(List.of(byEmail, picked, byEmail, bob));

        // verifications
        verify(ticketPeople).followingFolds(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactlyInAnyOrder(ANNIE, BOB);
        assertThat(shown).containsOnlyKeys(byEmail, picked, bob);
        assertThat(shown.get(picked).getSource()).isEqualTo(RequesterSource.TECHNICIAN_PICK);
    }

    @Test
    void shown_noRequesters_noLookup() {
        // setup
        stubPeople();

        // execution
        Map<RequesterPerson, ShownRequester> shown = reader.shown(List.of());

        // verifications
        assertThat(shown).isEmpty();
        verifyNoInteractions(ticketPeople);
    }

    @Test
    void shown_noPeopleBean_nothingEvenForARemovedContact() {
        // setup

        // execution
        Map<RequesterPerson, ShownRequester> shown = reader.shown(List.of(removed("Bob Ray", PHONE)));

        // verifications
        assertThat(shown).isEmpty();
    }

    @Test
    void idsOnTickets_joinedPerson_widenedByThePeople() {
        // setup
        stubPeople();
        when(ticketPeople.idsOnTickets(List.of(ANNIE))).thenReturn(List.of(ANNIE, ANNIE_FOLDED));

        // execution
        List<String> ids = reader.idsOnTickets(List.of(ANNIE));

        // verifications
        assertThat(ids).containsExactly(ANNIE, ANNIE_FOLDED);
    }

    @Test
    void idsOnTickets_noPeopleBean_givenIdsStayARestriction() {
        // setup

        // execution
        List<String> ids = reader.idsOnTickets(List.of(ANNIE));

        // verifications
        assertThat(ids).containsExactly(ANNIE);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void idsOnTickets_nothingAsked_noRestrictionAndNoLookup(List<String> asked) {
        // execution
        List<String> ids = reader.idsOnTickets(asked);

        // verifications
        assertThat(ids).isNotNull().isEmpty();
        verifyNoInteractions(ticketPeopleProvider);
    }

    private void stubPeople() {
        when(ticketPeopleProvider.getIfAvailable()).thenReturn(ticketPeople);
    }

    private static TicketPerson annie() {
        return TicketPerson.builder().profileId(ANNIE).displayName(NAME).jobTitle(TITLE).email(ADDRESS)
                .phones(List.of(new TicketPersonPhone(PHONE, TicketPersonPhoneType.MOBILE))).build();
    }

    private static RequesterPerson removed(String name, String phone) {
        return RequesterPerson.builder().profileId(BOB).source(TECHNICIAN_PICK).name(name).phone(phone).build();
    }
}
