package com.openframe.api.exception;

import com.openframe.api.security.GrantRefusal;
import lombok.Getter;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationDeniedException;

/**
 * The grant rules refuse a role, customers or a person to the caller. An access decision, so it is a Spring
 * Security refusal (403 in REST); GraphQL answers {@code GRANT_NOT_ALLOWED} with the reason.
 */
@Getter
public class GrantNotAllowedException extends AuthorizationDeniedException {

    /** Why the grant is refused. */
    private final GrantRefusal refusal;

    public GrantNotAllowedException(GrantRefusal refusal) {
        super(refusal.getMessage(), new AuthorizationDecision(false));
        this.refusal = refusal;
    }
}
