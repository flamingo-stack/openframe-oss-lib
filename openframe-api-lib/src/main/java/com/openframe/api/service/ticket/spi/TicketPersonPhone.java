package com.openframe.api.service.ticket.spi;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TicketPersonPhone {

    private String number;
    private TicketPersonPhoneType type;
}
