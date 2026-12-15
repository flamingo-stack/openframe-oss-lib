package com.openframe.gateway.security;

import com.nimbusds.jose.jwk.JWK;
import lombok.AllArgsConstructor;
import lombok.Getter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Map;

@Getter
@AllArgsConstructor
class AgentTokenKeySet {

    private final Map<String, JWK> keysById;
    private final Instant loadedAt;

    boolean has(String keyId) {
        return keysById.containsKey(keyId);
    }

    Flux<JWK> named(String keyId) {
        JWK key = keysById.get(keyId);
        return Mono.justOrEmpty(key).flux();
    }
}
