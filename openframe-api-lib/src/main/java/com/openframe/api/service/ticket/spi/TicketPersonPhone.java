package com.openframe.api.service.ticket.spi;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;

@Getter
@EqualsAndHashCode
@AllArgsConstructor
public class TicketPersonPhone {

    private final String number;
    private final TicketPersonPhoneType type;
}
