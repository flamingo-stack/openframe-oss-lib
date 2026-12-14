package com.openframe.gateway.security;

import com.nimbusds.jose.jwk.JWK;
import com.openframe.data.reactive.repository.agent.ReactiveAgentTokenKeyRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.time.Duration;

@Component
public class AgentTokenKeys {

    private final ReactiveAgentTokenKeyRepository keyRepository;
    private final Duration cacheTtl;
    private final Duration unknownKeyReloadAfter;
    private final long cacheMaxSize;

    public AgentTokenKeys(ReactiveAgentTokenKeyRepository keyRepository,
                          @Value("${openframe.security.agent-token.keys.cache-ttl:10m}") Duration cacheTtl,
                          @Value("${openframe.security.agent-token.keys.unknown-key-reload-after:30s}") Duration unknownKeyReloadAfter,
                          @Value("${openframe.security.agent-token.keys.cache-max-size:10000}") long cacheMaxSize) {
        this.keyRepository = keyRepository;
        this.cacheTtl = cacheTtl;
        this.unknownKeyReloadAfter = unknownKeyReloadAfter;
        this.cacheMaxSize = cacheMaxSize;
    }

    public Flux<JWK> of(String tenantId, String keyId) {
        throw new UnsupportedOperationException();
    }
}
