package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.ShownRequester;
import com.openframe.api.service.ticket.spi.TicketPeople;
import com.openframe.api.service.ticket.spi.TicketPerson;
import com.openframe.api.service.ticket.spi.TicketPersonPhone;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.springframework.util.CollectionUtils.isEmpty;

@Component
@RequiredArgsConstructor
public class TicketRequesterReader {

    private final ObjectProvider<TicketPeople> ticketPeople;

    public Map<RequesterPerson, ShownRequester> shown(Collection<RequesterPerson> requesters) {
        TicketPeople people = ticketPeople.getIfAvailable();
        if (people == null || requesters.isEmpty()) {
            return Map.of();
        }
        Set<String> profileIds = requesters.stream()
                .map(RequesterPerson::getProfileId)
                .collect(Collectors.toSet());
        Map<String, TicketPerson> peopleById = people.followingFolds(profileIds);
        Map<RequesterPerson, ShownRequester> shown = new HashMap<>();
        requesters.stream()
                .filter(requester -> isShown(requester, peopleById))
                .forEach(requester -> shown.put(requester, shownRequester(requester, peopleById)));
        return shown;
    }

    public List<String> idsOnTickets(List<String> requesterIds) {
        if (isEmpty(requesterIds)) {
            return requesterIds;
        }
        TicketPeople people = ticketPeople.getIfAvailable();
        return people == null ? requesterIds : people.idsOnTickets(requesterIds);
    }

    private static boolean isShown(RequesterPerson requester, Map<String, TicketPerson> peopleById) {
        return peopleById.containsKey(requester.getProfileId()) || requester.getName() != null;
    }

    private static ShownRequester shownRequester(RequesterPerson requester, Map<String, TicketPerson> peopleById) {
        TicketPerson person = peopleById.get(requester.getProfileId());
        return person == null ? removedContact(requester) : currentPerson(person, requester);
    }

    private static ShownRequester currentPerson(TicketPerson person, RequesterPerson requester) {
        return ShownRequester.builder()
                .profileId(person.getProfileId())
                .displayName(person.getDisplayName())
                .jobTitle(person.getJobTitle())
                .email(person.getEmail())
                .phones(person.getPhones())
                .source(requester.getSource())
                .build();
    }

    private static ShownRequester removedContact(RequesterPerson requester) {
        String name = requester.getName();
        String phone = requester.getPhone();
        RequesterSource source = requester.getSource();
        List<TicketPersonPhone> phones = phone == null ? List.of() : List.of(new TicketPersonPhone(phone, null));
        return ShownRequester.builder().displayName(name).phones(phones).source(source).build();
    }
}
