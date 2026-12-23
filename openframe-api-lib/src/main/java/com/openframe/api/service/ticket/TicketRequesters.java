package com.openframe.api.service.ticket;

import com.openframe.api.exception.ticket.TicketRequesterRefusedException;
import com.openframe.api.service.ticket.spi.TicketPeople;
import com.openframe.api.service.ticket.spi.TicketPerson;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketRequester;
import com.openframe.data.document.ticket.TicketRequesterMatch;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Component
@RequiredArgsConstructor
public class TicketRequesters {

    private final ObjectProvider<TicketPeople> ticketPeople;

    public void apply(Ticket ticket, String requesterId, String organizationIdBefore) {
        if (isAnotherPerson(ticket, requesterId)) {
            set(ticket, requesterId);
            return;
        }
        clearIfNotAtNewCustomer(ticket, organizationIdBefore);
    }

    public void requireAllowed(String requesterId, String organizationId) {
        TicketPeople people = requirePeople();
        TicketPerson person = people.byId(requesterId)
                .orElseThrow(() -> TicketRequesterRefusedException.notFound(requesterId));
        if (!person.isListed()) {
            throw TicketRequesterRefusedException.notEligible();
        }
        if (!person.isAt(organizationId)) {
            throw TicketRequesterRefusedException.otherCustomer();
        }
    }

    public void clear(Ticket ticket) {
        requirePeople();
        ticket.setRequesterPerson(null);
    }

    public void fillFromEmail(Ticket ticket) {
        TicketRequester matched = ticket.getRequester();
        if (matched == null) {
            return;
        }
        String accountId = matched.getAccountId();
        try {
            fillFromAccount(ticket, matched);
        } catch (RuntimeException failure) {
            log.error("Person of directory account {} not read, the ticket is created without a requester", accountId,
                    failure);
        }
    }

    public void fillFromSignIn(Ticket ticket, String personId) {
        if (!hasText(personId)) {
            return;
        }
        try {
            fillFromPerson(ticket, personId);
        } catch (RuntimeException failure) {
            log.error("Signed-in person not read ({}), the ticket is created without a requester",
                    failure.getClass().getName());
            log.debug("Signed-in person {} not read", personId, failure);
        }
    }

    private void fillFromPerson(Ticket ticket, String personId) {
        TicketPeople people = ticketPeople.getIfAvailable();
        if (people == null) {
            return;
        }
        String organizationId = ticket.getOrganizationId();
        people.byId(personId)
                .filter(TicketPerson::isListed)
                .filter(person -> person.isAt(organizationId))
                .map(TicketRequesters::signedInRequester)
                .ifPresent(ticket::setRequesterPerson);
    }

    private static RequesterPerson signedInRequester(TicketPerson person) {
        String profileId = person.getProfileId();
        return RequesterPerson.of(profileId, RequesterSource.FAE_SIGN_IN);
    }

    private void fillFromAccount(Ticket ticket, TicketRequester matched) {
        TicketPeople people = ticketPeople.getIfAvailable();
        if (people == null) {
            return;
        }
        String accountId = matched.getAccountId();
        String organizationId = ticket.getOrganizationId();
        RequesterSource source = sourceOf(matched);
        people.byDirectoryAccount(accountId)
                .filter(TicketPerson::isListed)
                .filter(person -> person.isAt(organizationId))
                .map(person -> RequesterPerson.of(person.getProfileId(), source))
                .ifPresent(ticket::setRequesterPerson);
    }

    private static RequesterSource sourceOf(TicketRequester matched) {
        boolean pickedByTechnician = matched.getMatchedBy() == TicketRequesterMatch.MANUAL;
        return pickedByTechnician ? RequesterSource.TECHNICIAN_PICK : RequesterSource.EMAIL_SENDER;
    }

    private void set(Ticket ticket, String requesterId) {
        String organizationId = ticket.getOrganizationId();
        requireAllowed(requesterId, organizationId);
        RequesterPerson picked = RequesterPerson.of(requesterId, RequesterSource.TECHNICIAN_PICK);
        ticket.setRequesterPerson(picked);
    }

    private boolean isAnotherPerson(Ticket ticket, String requesterId) {
        if (requesterId == null) {
            return false;
        }
        TicketPeople people = requirePeople();
        RequesterPerson stored = ticket.getRequesterPerson();
        if (stored == null) {
            return true;
        }
        String storedId = stored.getProfileId();
        return !storedId.equals(requesterId) && !isOnePerson(people, storedId, requesterId);
    }

    private static boolean isOnePerson(TicketPeople people, String storedId, String requesterId) {
        List<String> bothIds = List.of(storedId, requesterId);
        Map<String, TicketPerson> current = people.followingFolds(bothIds);
        TicketPerson stored = current.get(storedId);
        TicketPerson sent = current.get(requesterId);
        return stored != null && sent != null && stored.getProfileId().equals(sent.getProfileId());
    }

    private void clearIfNotAtNewCustomer(Ticket ticket, String organizationIdBefore) {
        String organizationId = ticket.getOrganizationId();
        RequesterPerson stored = ticket.getRequesterPerson();
        if (stored == null || Objects.equals(organizationId, organizationIdBefore)) {
            return;
        }
        String storedId = stored.getProfileId();
        if (isKnownToBeElsewhere(storedId, organizationId)) {
            ticket.setRequesterPerson(null);
        }
    }

    private boolean isKnownToBeElsewhere(String profileId, String organizationId) {
        TicketPeople people = ticketPeople.getIfAvailable();
        if (people == null) {
            return false;
        }
        List<String> ids = List.of(profileId);
        TicketPerson person = people.followingFolds(ids).get(profileId);
        return person != null && !person.isAt(organizationId);
    }

    private TicketPeople requirePeople() {
        TicketPeople people = ticketPeople.getIfAvailable();
        if (people == null) {
            throw TicketRequesterRefusedException.disabled();
        }
        return people;
    }
}
