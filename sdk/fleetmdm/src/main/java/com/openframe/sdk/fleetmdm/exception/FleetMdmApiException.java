package com.openframe.sdk.fleetmdm.exception;

import lombok.Getter;

@Getter
public class FleetMdmApiException extends FleetMdmException {

    private static final int CLIENT_ERROR_FROM = 400;
    private static final int SERVER_ERROR_FROM = 500;

    private final int statusCode;
    private final String responseBody;
    private final String reason;

    public FleetMdmApiException(String message, int statusCode, String responseBody) {
        this(message, statusCode, responseBody, null);
    }

    public FleetMdmApiException(String message, int statusCode, String responseBody, String reason) {
        super(message);
        this.statusCode = statusCode;
        this.responseBody = responseBody;
        this.reason = reason;
    }

    public String toString() {
        return "FleetMdmApiException(statusCode=" + this.getStatusCode() + ", responseBody=" + this.getResponseBody() + ")";
    }


    public boolean isRefusal() {
        int status = this.getStatusCode();
        return status >= CLIENT_ERROR_FROM && status < SERVER_ERROR_FROM;
    }
}
