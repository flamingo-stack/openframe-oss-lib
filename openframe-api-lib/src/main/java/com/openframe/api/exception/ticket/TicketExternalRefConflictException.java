package com.openframe.api.exception.ticket;

import com.openframe.core.exception.ErrorCode;
import lombok.Getter;
import org.springframework.http.HttpStatus;

import java.util.Map;

@Getter
public class TicketExternalRefConflictException extends TicketDomainException {

    private final String ticketId;

    public TicketExternalRefConflictException(String ticketId) {
        super(ErrorCode.CONFLICT, HttpStatus.CONFLICT,
                "This external reference is already set on ticket " + ticketId, Map.of("ticketId", ticketId));
        this.ticketId = ticketId;
    }
}
