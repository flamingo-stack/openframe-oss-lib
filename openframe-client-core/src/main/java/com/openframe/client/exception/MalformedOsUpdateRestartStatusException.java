package com.openframe.client.exception;

public class MalformedOsUpdateRestartStatusException extends RuntimeException {

    public MalformedOsUpdateRestartStatusException(String message) {
        super(message);
    }

    public MalformedOsUpdateRestartStatusException(String message, Throwable cause) {
        super(message, cause);
    }
}
