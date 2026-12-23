package com.openframe.security.authentication;

import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@EqualsAndHashCode
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public class SignedInPerson {

    private static final SignedInPerson NOBODY = new SignedInPerson(null, null);

    private final String personId;
    private final String sessionId;

    public static SignedInPerson of(String personId, String sessionId) {
        return new SignedInPerson(personId, sessionId);
    }

    public static SignedInPerson nobody() {
        return NOBODY;
    }

    public boolean isNobody() {
        return personId == null;
    }
}
