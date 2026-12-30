package com.openframe.gateway.security.access;

import com.openframe.access.AccessRefusedException;
import com.openframe.access.UnknownUserException;
import com.openframe.gateway.security.VerifiedTokenRefusal;
import lombok.Getter;
import org.springframework.security.oauth2.jwt.Jwt;

@Getter
public class UserAccessRefusedException extends AccessRefusedException implements VerifiedTokenRefusal {

    private static final String USER_NOT_FOUND = "The user does not exist in this tenant";

    private final Jwt token;
    private final String refusalReason;

    public UserAccessRefusedException(Jwt token, AccessRefusedException refused) {
        super(refused.getMessage());
        this.token = token;
        this.refusalReason = refused instanceof UnknownUserException ? USER_NOT_FOUND : USER_NOT_ACTIVE;
    }
}
