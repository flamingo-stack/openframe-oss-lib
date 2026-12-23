package com.openframe.security.authentication;

import com.openframe.core.exception.ErrorCode;

/**
 * A refusal that says why: REST and GraphQL answer it with its own code, message and reason (a grant rule's
 * {@code SELF}, {@code OWNER} …) instead of the plain {@code FORBIDDEN}.
 */
public interface ExplainedAccessDenial {

    /** The error code, e.g. {@code GRANT_NOT_ALLOWED}. */
    ErrorCode errorCode();

    /** What the client is told. */
    String getMessage();

    /** The machine-readable reason. */
    String reason();
}
