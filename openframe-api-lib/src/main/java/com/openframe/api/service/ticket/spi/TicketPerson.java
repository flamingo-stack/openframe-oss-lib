package com.openframe.api.service.ticket.spi;

import lombok.Builder;
import lombok.Getter;

import java.util.List;
import java.util.Set;

@Getter
@Builder
public class TicketPerson {

    private final String profileId;
    private final String displayName;
    private final String jobTitle;
    private final String email;
    @Builder.Default
    private final List<TicketPersonPhone> phones = List.of();
    @Builder.Default
    private final Set<String> organizationIds = Set.of();
    private final boolean listed;

    public boolean isAt(String organizationId) {
        return organizationId == null || organizationIds.contains(organizationId);
    }
}
