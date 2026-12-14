package com.openframe.access;

import java.io.Serial;

/**
 * The access could not be read (a datastore error). The request is refused with 503, never let through and never
 * answered as signed out.
 */
public class AccessLookupException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public AccessLookupException(String message, Throwable cause) {
        super(message, cause);
    }
}
