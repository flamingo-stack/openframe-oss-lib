package com.openframe.data.pinot.repository.exception;

public class PinotQueryTimeoutException extends PinotQueryException {
    public PinotQueryTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
