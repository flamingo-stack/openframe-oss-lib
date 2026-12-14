package com.openframe.gateway.security;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.mongodb.reactivestreams.client.MongoDatabase;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.openframe.data.document.agent.AgentTokenKey;
import com.openframe.data.reactive.repository.agent.ReactiveAgentTokenKeyRepository;
import com.openframe.security.jwt.RsaPems;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.ReactiveMongoDatabaseFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.context.ContextView;

import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentMap;

@Component
public class AgentTokenKeys {

    private static final boolean KEEP_SHARED_LOAD_ON_CANCEL = true;
    private static final String DATABASE_AND_TENANT_SEPARATOR = "/";

    private final ReactiveAgentTokenKeyRepository keyRepository;
    private final ReactiveMongoDatabaseFactory databaseFactory;
    private final Duration unknownKeyReloadAfter;
    private final Duration readTimeout;
    private final ConcurrentMap<String, CompletableFuture<AgentTokenKeySet>> keySetsByDatabaseAndTenant;

    public AgentTokenKeys(ReactiveAgentTokenKeyRepository keyRepository,
                          ReactiveMongoDatabaseFactory databaseFactory,
                          @Value("${openframe.security.agent-token.keys.cache-ttl:10m}") Duration cacheTtl,
                          @Value("${openframe.security.agent-token.keys.unknown-key-reload-after:30s}") Duration unknownKeyReloadAfter,
                          @Value("${openframe.security.agent-token.keys.cache-max-size:10000}") long cacheMaxSize,
                          @Value("${openframe.security.agent-token.keys.read-timeout:2s}") Duration readTimeout) {
        this.keyRepository = keyRepository;
        this.databaseFactory = databaseFactory;
        this.unknownKeyReloadAfter = unknownKeyReloadAfter;
        this.readTimeout = readTimeout;
        AsyncCache<String, AgentTokenKeySet> cache = Caffeine.newBuilder()
                .maximumSize(cacheMaxSize)
                .expireAfterWrite(cacheTtl)
                .buildAsync();
        this.keySetsByDatabaseAndTenant = cache.asMap();
    }

    public Flux<JWK> of(String tenantId, String keyId) {
        if (!StringUtils.hasText(keyId)) {
            return Flux.empty();
        }
        return Mono.defer(databaseFactory::getMongoDatabase)
                .map(MongoDatabase::getName)
                .flatMap(database -> keySetFor(database, tenantId, keyId))
                .flatMapMany(keySet -> keySet.named(keyId));
    }

    private Mono<AgentTokenKeySet> keySetFor(String database, String tenantId, String keyId) {
        String cacheKey = database + DATABASE_AND_TENANT_SEPARATOR + tenantId;
        return Mono.deferContextual(context -> current(cacheKey, tenantId, keyId, context));
    }

    private Mono<AgentTokenKeySet> current(String cacheKey, String tenantId, String keyId, ContextView context) {
        CompletableFuture<AgentTokenKeySet> cached = keySetsByDatabaseAndTenant.get(cacheKey);
        if (cached != null && !answers(cached, keyId)) {
            keySetsByDatabaseAndTenant.remove(cacheKey, cached);
        }
        CompletableFuture<AgentTokenKeySet> current =
                keySetsByDatabaseAndTenant.computeIfAbsent(cacheKey, key -> load(tenantId, context));
        return Mono.fromFuture(current, KEEP_SHARED_LOAD_ON_CANCEL);
    }

    private boolean answers(CompletableFuture<AgentTokenKeySet> cached, String keyId) {
        if (!cached.isDone()) {
            return true;
        }
        if (cached.isCompletedExceptionally()) {
            return false;
        }
        AgentTokenKeySet keySet = cached.join();
        Instant reloadAllowedFrom = keySet.getLoadedAt().plus(unknownKeyReloadAfter);
        return keySet.has(keyId) || Instant.now().isBefore(reloadAllowedFrom);
    }

    private CompletableFuture<AgentTokenKeySet> load(String tenantId, ContextView context) {
        return keyRepository.findByTenantIdAndActiveTrue(tenantId)
                .collectMap(AgentTokenKey::getKeyId, AgentTokenKeys::publicKeyOf)
                .map(AgentTokenKeys::loadedNow)
                .timeout(readTimeout)
                .contextWrite(context)
                .toFuture();
    }

    private static AgentTokenKeySet loadedNow(Map<String, JWK> keysById) {
        Instant now = Instant.now();
        return new AgentTokenKeySet(keysById, now);
    }

    private static JWK publicKeyOf(AgentTokenKey stored) {
        String publicPem = stored.getPublicPem();
        RSAPublicKey publicKey = RsaPems.publicKey(publicPem);
        String keyId = stored.getKeyId();
        return new RSAKey.Builder(publicKey).keyID(keyId).build();
    }
}
