package com.openframe.api.dto.ticket;

import com.openframe.api.service.ticket.spi.TicketPersonPhone;
import com.openframe.data.document.ticket.RequesterSource;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShownRequester {

    private String profileId;
    private String displayName;
    private String jobTitle;
    private String email;
    @Builder.Default
    private List<TicketPersonPhone> phones = List.of();
    private RequesterSource source;
}
