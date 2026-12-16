package com.openframe.authz.keys.signing;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.openframe.authz.exception.UnknownTenantException;
import com.openframe.authz.keys.PemUtil;
import com.openframe.authz.service.auth.TenantServiceClients;
import com.openframe.authz.service.tenant.TenantService;
import com.openframe.data.document.tenant.TenantKey;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static com.openframe.authz.keys.signing.KmsKeyVersions.isKms;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * A tenant's token signing keys: which one signs, which ones JWKS publishes, and their rotation. A new key is
 * published (pending) before it signs, and a key retired by rotation stays published for the grace. With KMS signing
 * on, new keys are Cloud KMS key versions; otherwise encrypted local keys as before. One rotation at a time per
 * tenant across pods: whoever sets {@code rotationStartedAt} on the active key creates the next one. Before its first
 * KMS key a tenant gets its internal service client: from then on it cannot sign its service tokens itself. Within a
 * pod one call creates a tenant's first key and calls arriving meanwhile wait for it, so they make no versions of
 * their own.
 */
@Slf4j
@Component
public class TenantSigningKeys {

    private static final String ID = "_id";
    private static final String TENANT_ID = "tenantId";
    private static final String ACTIVE = "active";
    private static final String PENDING = "pending";
    private static final String RETIRED_AT = "retiredAt";
    private static final String ROTATED_AT = "rotatedAt";
    private static final String ROTATION_STARTED_AT = "rotationStartedAt";
    // a rotation whose start failed is tried again after this
    private static final Duration ROTATION_LOCK = Duration.ofMinutes(5);
    // longer than a KMS version takes to generate, with its request timeouts
    private static final Duration CREATION_WAIT = Duration.ofMinutes(1);

    private final MongoTemplate mongo;
    private final LocalSigningKeys local;
    private final KmsKeyVersions versions;
    private final SigningProperties properties;
    private final TenantService tenants;
    private final Clock clock;
    private final Executor rotations;
    private final ConcurrentMap<String, CompletableFuture<TenantKey>> creating = new ConcurrentHashMap<>();

    @Autowired
    public TenantSigningKeys(MongoTemplate mongo, LocalSigningKeys local, ObjectProvider<KmsSigningClient> kms,
                             SigningProperties properties, TenantService tenants, TenantServiceClients serviceClients) {
        // a KMS version takes seconds to generate: the token that finds a rotation due never waits for it
        this(mongo, local, kms.getIfAvailable(() -> KmsSigningClient.UNAVAILABLE), properties, tenants, serviceClients,
                Clock.systemUTC(), Executors.newVirtualThreadPerTaskExecutor());
    }

    TenantSigningKeys(MongoTemplate mongo, LocalSigningKeys local, KmsSigningClient kms, SigningProperties properties,
                      TenantService tenants, TenantServiceClients serviceClients, Clock clock) {
        this(mongo, local, kms, properties, tenants, serviceClients, clock, Runnable::run);
    }

    TenantSigningKeys(MongoTemplate mongo, LocalSigningKeys local, KmsSigningClient kms, SigningProperties properties,
                      TenantService tenants, TenantServiceClients serviceClients, Clock clock, Executor rotations) {
        this.mongo = mongo;
        this.local = local;
        this.versions = new KmsKeyVersions(mongo, kms, properties, serviceClients, clock);
        this.properties = properties;
        this.tenants = tenants;
        this.clock = clock;
        this.rotations = rotations;
    }

    /** The key the tenant's next token is signed with; promotes a matured pending key and starts a due rotation. */
    public SigningKey signingKey(String tenantId) {
        Optional<TenantKey> pending = pendingOfCurrentMode(tenantId);
        TenantKey current = findActive(tenantId)
                .map(active -> pending.filter(this::matured).map(next -> takeOver(tenantId, active, next)).orElse(active))
                .orElseGet(() -> pending.flatMap(key -> promote(tenantId, key)).orElseGet(() -> createActive(tenantId)));
        if (rollingBack(current)) {
            return toSigningKey(replaceAtOnce(tenantId, current));
        }
        if (shouldStartRotation(pending.isPresent(), current)) {
            rotations.execute(() -> startRotation(tenantId, current));
        }
        return toSigningKey(current);
    }

    /**
     * Public keys for the tenant's JWKS: active, pending, and retired by rotation within the grace. Never creates a
     * key: a tenant without one gets it with its first token, and a gateway refetches JWKS for an unknown kid.
     */
    public JWKSet publishedKeys(String tenantId) {
        Instant graceStart = clock.instant().minus(properties.getRetiredKeyGrace());
        Criteria published = new Criteria().orOperator(where(ACTIVE).is(true), where(PENDING).is(true),
                where(RETIRED_AT).gt(graceStart));
        Criteria tenantKeys = new Criteria().andOperator(where(TENANT_ID).is(tenantId), published);
        List<JWK> keys = mongo.find(query(tenantKeys), TenantKey.class).stream()
                .map(TenantSigningKeys::publicJwk)
                .toList();
        if (isUnknownTenant(keys, tenantId)) {
            throw new UnknownTenantException(tenantId);
        }
        return new JWKSet(keys);
    }

    private TenantKey activeKey(String tenantId) {
        return findActive(tenantId)
                .or(() -> pendingOfCurrentMode(tenantId).flatMap(key -> promote(tenantId, key)))
                .orElseGet(() -> createActive(tenantId));
    }

    private TenantKey createActive(String tenantId) {
        if (!tenants.exists(tenantId)) {
            log.debug("Refusing to create a signing key for unknown tenantId='{}'", tenantId);
            throw new UnknownTenantException(tenantId);
        }
        CompletableFuture<TenantKey> mine = new CompletableFuture<>();
        CompletableFuture<TenantKey> running = creating.putIfAbsent(tenantId, mine);
        if (running != null) {
            return awaitCreated(tenantId, running);
        }
        try {
            TenantKey created = findActive(tenantId).orElseGet(() -> insertActive(tenantId));
            mine.complete(created);
            return created;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            creating.remove(tenantId, mine);
            mine.completeExceptionally(new IllegalStateException("Signing key creation did not finish"));
        }
    }

    // Each waiting caller gets its own exception: a shared one would collect the others' suppressed ones
    private static TenantKey awaitCreated(String tenantId, CompletableFuture<TenantKey> creation) {
        try {
            return creation.get(CREATION_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Signing key of tenantId='" + tenantId + "' could not be created",
                    e.getCause());
        } catch (TimeoutException e) {
            throw new IllegalStateException("Signing key of tenantId='" + tenantId + "' is still being created", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted waiting for the signing key of tenantId='" + tenantId + "'",
                    e);
        }
    }

    private TenantKey insertActive(String tenantId) {
        TenantKey key = newKey(tenantId);
        key.setActive(true);
        try {
            mongo.insert(key);
            log.info("Created signing key for tenantId='{}' kid='{}' kms={}", tenantId, key.getKeyId(), isKms(key));
            return key;
        } catch (DuplicateKeyException e) {
            // another pod created the tenant's active key first (unique tenantId+active index): use theirs
            log.info("Signing key for tenantId='{}' was created concurrently, using the stored one", tenantId);
            versions.disableQuietly(key);
            return findActive(tenantId).orElseThrow(() -> e);
        } catch (RuntimeException e) {
            versions.disableQuietly(key);
            throw e;
        }
    }

    private boolean shouldStartRotation(boolean hasPending, TenantKey current) {
        return !hasPending && rotationDue(current);
    }

    private boolean isUnknownTenant(List<JWK> keys, String tenantId) {
        return keys.isEmpty() && !tenants.exists(tenantId);
    }

    private boolean matured(TenantKey pending) {
        return !pending.getActivatesAt().isAfter(clock.instant());
    }

    private TenantKey takeOver(String tenantId, TenantKey active, TenantKey matured) {
        retireByRotation(active);
        // revoked meanwhile: neither key may sign, a new one replaces them
        return promote(tenantId, matured).orElseGet(() -> activeKey(tenantId));
    }

    // KMS signing was switched off, maybe because KMS is down: a local key replaces the KMS key without the publish
    // lead. It is stored, so published, before it signs; the KMS key stays published for the grace.
    private TenantKey replaceAtOnce(String tenantId, TenantKey kmsKey) {
        retireByRotation(kmsKey);
        log.info("KMS signing is off: tenantId='{}' signs with a local key from now on", tenantId);
        return activeKey(tenantId);
    }

    // A pending key of the mode just switched away from never signs; unpublished, it is disabled like a revoked one
    private Optional<TenantKey> pendingOfCurrentMode(String tenantId) {
        Optional<TenantKey> pending = findPending(tenantId);
        pending.filter(key -> !isOfCurrentMode(key)).ifPresent(this::dropPending);
        return pending.filter(this::isOfCurrentMode);
    }

    private boolean isOfCurrentMode(TenantKey pending) {
        return isKms(pending) == kmsSigning(properties);
    }

    private void dropPending(TenantKey pending) {
        mongo.updateFirst(query(where(ID).is(pending.getId()).and(PENDING).is(true)), new Update().set(PENDING, false),
                TenantKey.class);
    }

    private boolean rollingBack(TenantKey active) {
        return isKms(active) && !kmsSigning(properties);
    }

    private void retireByRotation(TenantKey active) {
        Instant now = clock.instant();
        Query stillActive = query(where(ID).is(active.getId()).and(ACTIVE).is(true));
        Update retired = new Update().set(ACTIVE, false).set(RETIRED_AT, now).set(ROTATED_AT, now);
        mongo.updateFirst(stillActive, retired, TenantKey.class);
    }

    // Another pod may have promoted it (or another key) already: the stored active key wins either way
    private Optional<TenantKey> promote(String tenantId, TenantKey pending) {
        Query stillPending = query(where(ID).is(pending.getId()).and(PENDING).is(true));
        Update activate = new Update().set(PENDING, false).set(ACTIVE, true);
        try {
            mongo.updateFirst(stillPending, activate, TenantKey.class);
        } catch (DuplicateKeyException e) {
            log.debug("Another signing key of tenantId='{}' became active first", tenantId);
        }
        return findActive(tenantId);
    }

    // Only with KMS signing on: with the switch off keys stay as they are (criterion 11), a rollback replaces the KMS key
    private boolean rotationDue(TenantKey active) {
        if (!kmsSigning(properties)) {
            return false;
        }
        if (!isKms(active)) {
            return true;
        }
        Instant createdAt = active.getCreatedAt();
        return createdAt != null && !createdAt.plus(properties.getRotationPeriod()).isAfter(clock.instant());
    }

    // Runs after the token is signed; the current key keeps signing whatever happens, retried after the lock expires
    private void startRotation(String tenantId, TenantKey active) {
        TenantKey next = null;
        try {
            if (findPending(tenantId).isPresent() || !lockRotation(active)) {
                return;
            }
            next = newKey(tenantId);
            next.setPending(true);
            next.setActivatesAt(clock.instant().plus(properties.getPublishLead()));
            mongo.insert(next);
            log.info("Rotating signing key of tenantId='{}': kid='{}' signs from {}", tenantId, next.getKeyId(),
                    next.getActivatesAt());
        } catch (RuntimeException e) {
            if (next != null) {
                versions.disableQuietly(next);
            }
            log.warn("Could not start signing key rotation for tenantId='{}', kid='{}' keeps signing", tenantId,
                    active.getKeyId(), e);
        }
    }

    private boolean lockRotation(TenantKey active) {
        Instant now = clock.instant();
        Criteria free = new Criteria().orOperator(where(ROTATION_STARTED_AT).is(null),
                where(ROTATION_STARTED_AT).lt(now.minus(ROTATION_LOCK)));
        Criteria lockable = new Criteria().andOperator(where(ID).is(active.getId()), where(ACTIVE).is(true), free);
        Update lock = new Update().set(ROTATION_STARTED_AT, now);
        return mongo.updateFirst(query(lockable), lock, TenantKey.class).getModifiedCount() > 0;
    }

    private TenantKey newKey(String tenantId) {
        TenantKey key = kmsSigning(properties) ? versions.newKey(tenantId) : local.newKey(tenantId);
        key.setCreatedAt(clock.instant());
        return key;
    }

    private SigningKey toSigningKey(TenantKey key) {
        return isKms(key) ? versions.signingKey(key) : local.signingKey(key);
    }

    private Optional<TenantKey> findActive(String tenantId) {
        return Optional.ofNullable(mongo.findOne(query(where(TENANT_ID).is(tenantId).and(ACTIVE).is(true)),
                TenantKey.class));
    }

    private Optional<TenantKey> findPending(String tenantId) {
        return Optional.ofNullable(mongo.findOne(query(where(TENANT_ID).is(tenantId).and(PENDING).is(true)),
                TenantKey.class));
    }

    private static boolean kmsSigning(SigningProperties properties) {
        return properties.getKms().isEnabled();
    }

    private static JWK publicJwk(TenantKey key) {
        return new RSAKey.Builder(PemUtil.parsePublicKey(key.getPublicPem()))
                .keyID(key.getKeyId())
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .build();
    }
}
