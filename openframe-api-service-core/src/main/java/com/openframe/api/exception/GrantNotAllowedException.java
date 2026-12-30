package com.openframe.api.exception;

import com.openframe.api.security.GrantRefusal;
import com.openframe.core.exception.ErrorCode;
import com.openframe.security.authentication.ExplainedAccessDenial;
import lombok.Getter;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationDeniedException;

/**
 * The grant rules refuse a role, customers or a person to the caller. An access decision, so it is a Spring
 * Security refusal (403 in REST); GraphQL answers {@code GRANT_NOT_ALLOWED} with the reason.
 */
@Getter
public class GrantNotAllowedException extends AuthorizationDeniedException implements ExplainedAccessDenial {

    /** Why the grant is refused. */
    private final GrantRefusal refusal;

    public GrantNotAllowedException(GrantRefusal refusal) {
        super(refusal.getMessage(), new AuthorizationDecision(false));
        this.refusal = refusal;
    }

    @Override
    public ErrorCode errorCode() {
        return ErrorCode.GRANT_NOT_ALLOWED;
    }

    @Override
    public String reason() {
        return refusal.name();
    }
}
