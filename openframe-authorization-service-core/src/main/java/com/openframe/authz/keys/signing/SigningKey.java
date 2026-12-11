package com.openframe.authz.keys.signing;

/** A tenant key that signs JWS input with RS256. */
public interface SigningKey {

    String kid();

    byte[] sign(byte[] signingInput);
}
