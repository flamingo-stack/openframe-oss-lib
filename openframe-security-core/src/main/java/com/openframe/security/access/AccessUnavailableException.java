package com.openframe.security.access;

import org.springframework.security.core.AuthenticationException;

/** The access store could not answer; the request gets 503, never 401, so nobody is signed out. */
public class AccessUnavailableException extends AuthenticationException {

    public AccessUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
