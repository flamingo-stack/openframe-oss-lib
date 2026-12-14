package com.openframe.access;

import org.springframework.security.core.AuthenticationException;

import java.io.Serial;

/**
 * The stored data refuses the request for good: an inactive person, a key wider than its owner, a role that does
 * not exist. A failed authentication (401), not an outage.
 */
public class AccessRefusedException extends AuthenticationException {

    @Serial
    private static final long serialVersionUID = 1L;

    public AccessRefusedException(String message) {
        super(message);
    }
}
