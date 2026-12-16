package com.openframe.api.dto.ticket;

import com.openframe.api.service.ticket.spi.TicketPersonPhone;
import com.openframe.data.document.ticket.RequesterSource;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

@Getter
@Builder
public class ShownRequester {

    private final String profileId;
    private final String displayName;
    private final String jobTitle;
    private final String email;
    @Builder.Default
    private final List<TicketPersonPhone> phones = List.of();
    private final RequesterSource source;
}
