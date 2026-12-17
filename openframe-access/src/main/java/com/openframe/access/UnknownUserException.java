package com.openframe.access;

import java.io.Serial;

/** No person with this id in this tenant's store; a refusal, unless the caller is super-tenant staff. */
public class UnknownUserException extends AccessRefusedException {

    @Serial
    private static final long serialVersionUID = 1L;

    public UnknownUserException(String userId) {
        super("user not found: " + userId);
    }
}
