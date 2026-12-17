package com.openframe.api.exception.ticket;

import com.openframe.core.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public class TicketRequesterRefusedException extends TicketDomainException {

    public static final String FIELD = "requesterId";

    private TicketRequesterRefusedException(ErrorCode errorCode, HttpStatus httpStatus, String message) {
        super(errorCode, httpStatus, message);
    }

    public static TicketRequesterRefusedException forbidden() {
        return refusal(ErrorCode.TICKET_REQUESTER_FORBIDDEN, "Only a technician can set the requester.");
    }

    public static TicketRequesterRefusedException disabled() {
        return refusal(ErrorCode.TICKET_REQUESTER_DISABLED, "Requesters are not turned on.");
    }

    public static TicketRequesterRefusedException notFound(String requesterId) {
        return refusal(ErrorCode.TICKET_REQUESTER_NOT_FOUND, "Requester not found: " + requesterId);
    }

    public static TicketRequesterRefusedException notEligible() {
        return refusal(ErrorCode.TICKET_REQUESTER_NOT_ELIGIBLE, "This person cannot be a requester.");
    }

    public static TicketRequesterRefusedException otherCustomer() {
        return refusal(ErrorCode.TICKET_REQUESTER_OTHER_CUSTOMER, "Pick a person at this customer.");
    }

    private static TicketRequesterRefusedException refusal(ErrorCode errorCode, String message) {
        int status = errorCode.getHttpStatus();
        HttpStatus httpStatus = HttpStatus.valueOf(status);
        return new TicketRequesterRefusedException(errorCode, httpStatus, message);
    }
}
