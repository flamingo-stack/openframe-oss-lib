package com.openframe.authz.security;

import org.springframework.security.authentication.BadCredentialsException;

public class LoginThrottledException extends BadCredentialsException {

    private static final String BAD_CREDENTIALS = "Bad credentials";

    public LoginThrottledException() {
        super(BAD_CREDENTIALS);
    }
}
