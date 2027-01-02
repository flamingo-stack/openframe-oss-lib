package com.openframe.security.jwt;

import org.springframework.security.oauth2.jwt.Jwt;

public final class PersonTokenClaims {

    public static final String TOKEN_USE = "token_use";
    public static final String CLIENT_PERSON = "client-person";
    public static final String TENANT_ID = "tenant_id";
    public static final String MACHINE_ID = "machine_id";
    public static final String PERSON_ID = "person_id";
    public static final String SESSION_ID = "sid";
    public static final String NOT_AN_ACCESS_TOKEN = "A person token is not an access token";

    private PersonTokenClaims() {
    }

    public static boolean isPersonToken(Jwt jwt) {
        String tokenUse = jwt.getClaimAsString(TOKEN_USE);
        return CLIENT_PERSON.equals(tokenUse);
    }
}
