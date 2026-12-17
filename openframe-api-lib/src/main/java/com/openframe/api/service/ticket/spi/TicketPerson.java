package com.openframe.api.service.ticket.spi;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Set;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TicketPerson {

    private String profileId;
    private String displayName;
    private String jobTitle;
    private String email;
    @Builder.Default
    private List<TicketPersonPhone> phones = List.of();
    @Builder.Default
    private Set<String> organizationIds = Set.of();
    private boolean listed;

    public boolean isAt(String organizationId) {
        return organizationId == null || organizationIds.contains(organizationId);
    }
}
