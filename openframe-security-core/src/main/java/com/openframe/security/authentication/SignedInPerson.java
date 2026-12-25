package com.openframe.security.authentication;

import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@EqualsAndHashCode
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public class SignedInPerson {

    private static final SignedInPerson NOBODY = new SignedInPerson(null);

    private final String personId;

    public static SignedInPerson of(String personId) {
        return new SignedInPerson(personId);
    }

    public static SignedInPerson nobody() {
        return NOBODY;
    }
}
