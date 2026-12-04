package com.openframe.data.service;

/** Identifies a missing source object when copying a stored attachment. */
public class GcsCopySourceNotFoundException extends IllegalStateException {

    private static final String MESSAGE = "Immutable copy source is unavailable";

    public GcsCopySourceNotFoundException() {
        super(MESSAGE);
    }

    public GcsCopySourceNotFoundException(Throwable cause) {
        super(MESSAGE, cause);
    }
}
