package com.openframe.access;

import java.io.Serial;

/** The access could not be read; the request gets 503. */
public class AccessLookupException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public AccessLookupException(String message, Throwable cause) {
        super(message, cause);
    }
}
