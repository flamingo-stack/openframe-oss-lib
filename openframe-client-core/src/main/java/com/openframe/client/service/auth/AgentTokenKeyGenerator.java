package com.openframe.client.service.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class AgentTokenKeyGenerator {

    private static final int KEY_SIZE = 2048;

    public RSAKey generate() {
        String keyId = UUID.randomUUID().toString();
        try {
            return new RSAKeyGenerator(KEY_SIZE).keyID(keyId).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("Agent token signing key not generated", e);
        }
    }
}
