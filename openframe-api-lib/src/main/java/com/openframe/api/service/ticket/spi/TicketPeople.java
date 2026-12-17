package com.openframe.api.service.ticket.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface TicketPeople {

    Optional<TicketPerson> byId(String profileId);

    Optional<TicketPerson> byDirectoryAccount(String directoryAccountId);

    Map<String, TicketPerson> followingFolds(Collection<String> profileIds);

    List<String> idsOnTickets(Collection<String> profileIds);
}
