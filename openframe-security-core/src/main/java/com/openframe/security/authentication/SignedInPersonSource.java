package com.openframe.security.authentication;

public interface SignedInPersonSource {

    SignedInPerson signedInFor(AuthPrincipal agent);
}
