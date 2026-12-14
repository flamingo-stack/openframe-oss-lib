package com.openframe.client.service.auth;

import com.nimbusds.jose.jwk.RSAKey;
import org.springframework.stereotype.Component;

@Component
public class AgentTokenKeyGenerator {

    public RSAKey generate() {
        throw new UnsupportedOperationException();
    }
}
