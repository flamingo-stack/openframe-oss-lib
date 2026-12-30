package com.openframe.access;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;

import java.io.Serial;

/**
 * The stored data refuses the request: 401. An inactive or unknown person, or an API key that is unknown, disabled,
 * expired or wider than its owner. A role that no longer exists is not refused here: its holder has no permissions.
 * It carries {@code invalid_token}, so a bearer entry point answers {@code WWW-Authenticate: Bearer
 * error="invalid_token"} as for any other dead token. The error has no description on purpose: the message names our
 * record ids and stays in the logs.
 */
public class AccessRefusedException extends OAuth2AuthenticationException {

    @Serial
    private static final long serialVersionUID = 1L;

    public AccessRefusedException(String message) {
        super(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN), message);
    }
}
