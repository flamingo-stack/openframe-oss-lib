package com.openframe.security.jwt;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RsaPems {

    public static RSAPublicKey publicKey(String pem) {
        throw new UnsupportedOperationException();
    }

    public static RSAPrivateKey privateKey(String pem) {
        throw new UnsupportedOperationException();
    }

    public static String pem(RSAPublicKey key) {
        throw new UnsupportedOperationException();
    }

    public static String pem(RSAPrivateKey key) {
        throw new UnsupportedOperationException();
    }
}
