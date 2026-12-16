package com.openframe.access;

import org.springframework.security.core.AuthenticationException;

import java.io.Serial;

/** The stored data refuses the request (inactive person, key wider than its owner, unknown role): 401. */
public class AccessRefusedException extends AuthenticationException {

    @Serial
    private static final long serialVersionUID = 1L;

    public AccessRefusedException(String message) {
        super(message);
    }
}
