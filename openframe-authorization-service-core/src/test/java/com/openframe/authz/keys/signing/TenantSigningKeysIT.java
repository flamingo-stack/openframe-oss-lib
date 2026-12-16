package com.openframe.authz.keys.signing;

import com.mongodb.client.MongoClients;
import com.mongodb.client.model.IndexOptions;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import com.openframe.authz.exception.UnknownTenantException;
import com.openframe.authz.keys.AuthenticationKeyPair;
import com.openframe.authz.keys.KeyGeneratorProperties;
import com.openframe.authz.keys.RsaAuthenticationKeyPairGenerator;
import com.openframe.authz.service.auth.TenantServiceClients;
import com.openframe.authz.service.tenant.TenantService;
import com.openframe.core.crypto.kms.FakeKmsClient;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.core.crypto.service.SecretPurpose;
import com.openframe.core.exception.EncryptionException;
import com.openframe.data.document.tenant.TenantKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.Executor;
import java.util.List;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.bson.Document;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * Signing keys of a tenant against a real Mongo (conditional updates and the unique active index matter here)
 * and an in-memory KMS. Criteria 3-9 and the rotation of 12 of CU-86afmtvhg.
 */
@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TenantSigningKeysIT {

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7"));
    private static final String TEMPLATE = "projects/p/locations/l/keyRings/signing/cryptoKeys/{tenantId}";
    private static final Instant T0 = Instant.parse("2026-12-04T10:00:00Z");

    private static MongoTemplate mongo;

    private final MutableClock clock = new MutableClock(T0);
    private final FakeKmsSigningClient kms = new FakeKmsSigningClient();
    private final TenantService tenants = mock(TenantService.class);
    private final TenantServiceClients serviceClients = mock(TenantServiceClients.class);
    private final EncryptionService encryption =
            EncryptionService.withKms(new FakeKmsClient(), "fake-kms://tenant-{tenantId}", true, null, null);
    private final RsaAuthenticationKeyPairGenerator generator = new RsaAuthenticationKeyPairGenerator(generatorProps());
    private final LocalSigningKeys local = new LocalSigningKeys(encryption, generator);

    @BeforeAll
    static void connect() {
        mongo = new MongoTemplate(MongoClients.create(MONGO.getConnectionString()), "signing_it");
    }


    @BeforeEach
    void setUp() {
        mongo.dropCollection(TenantKey.class);
        // the prod index: one active key per tenant
        mongo.getCollection("tenant_keys").createIndex(new Document("tenantId", 1).append("active", 1),
                new IndexOptions().unique(true)
                        .partialFilterExpression(new Document("active", true)));
        when(tenants.exists("acme")).thenReturn(true);
    }

    // --- criterion 3, 8, 1: a new tenant with KMS signing on gets a KMS key and signs with it at once

    @Test
    void newTenantGetsKmsKeyRegisteredWithoutPrivateKey() throws Exception {
        TenantSigningKeys keys = kmsOn();

        SigningKey key = keys.signingKey("acme");

        assertThat(kms.created).containsExactly(keyName("acme") + "/cryptoKeyVersions/1");
        TenantKey doc = onlyKey("acme");
        String version = kms.created.getFirst();
        RSAKey expectedPublic = new RSAKey.Builder(kms.publicKey(version)).build();
        assertThat(doc.isActive()).isTrue();
        assertThat(doc.getKmsKeyVersion()).isEqualTo(version);
        assertThat(doc.getPrivateEncrypted()).isNull();
        assertThat(doc.getPublicPem()).isEqualTo(kms.publicKeyPem(version));
        assertThat(doc.getKeyId()).isEqualTo(expectedPublic.computeThumbprint().toString());
        assertThat(key.kid()).isEqualTo(doc.getKeyId());
    }

    @Test
    void kmsKeySignsThroughKmsAndTheSignatureVerifiesWithItsPublicKey() throws Exception {
        TenantSigningKeys keys = kmsOn();
        SigningKey key = keys.signingKey("acme");
        byte[] input = "header.payload".getBytes();

        byte[] signature = key.sign(input);

        String version = kms.created.getFirst();
        assertThat(kms.signedWith).containsExactly(version);
        java.security.Signature verifier = java.security.Signature.getInstance("SHA256withRSA");
        verifier.initVerify(kms.publicKey(version));
        verifier.update(input);
        assertThat(verifier.verify(signature)).isTrue();
    }

    @Test
    void withTheSwitchOffANewTenantGetsAnEncryptedLocalKeyAsToday() {
        TenantSigningKeys keys = kmsOff();

        SigningKey key = keys.signingKey("acme");

        TenantKey doc = onlyKey("acme");
        assertThat(doc.isActive()).isTrue();
        assertThat(doc.getKmsKeyVersion()).isNull();
        assertThat(doc.getKeyId()).startsWith("kid-").isEqualTo(key.kid());
        assertThat(doc.getPrivateEncrypted()).doesNotContain("PRIVATE KEY");
        assertThat(encryption.decrypt(doc.getPrivateEncrypted(), signingContext("acme"))).contains("PRIVATE KEY");
        assertThat(kms.created).isEmpty();
    }

    @Test
    void noKeyIsCreatedForAnUnknownTenant() {
        when(tenants.exists("made-up")).thenReturn(false);

        assertThatThrownBy(() -> kmsOn().signingKey("made-up")).isInstanceOf(UnknownTenantException.class);
        assertThatThrownBy(() -> kmsOn().publishedKeys("made-up")).isInstanceOf(UnknownTenantException.class);

        assertThat(mongo.count(new Query(), TenantKey.class)).isZero();
        assertThat(kms.created).isEmpty();
    }

    @Test
    void aLocalKeyEncryptedForAnotherTenantIsRefused() {
        AuthenticationKeyPair pair = generator.generate();
        TenantKey stolen = localDoc("acme", pair, true);
        stolen.setPrivateEncrypted(encryption.encrypt(pair.privatePem(), signingContext("globex")));
        stolen.setCreatedAt(T0);
        mongo.insert(stolen);

        assertThatThrownBy(() -> kmsOff().signingKey("acme").sign("x".getBytes()))
                .isInstanceOf(EncryptionException.class);
    }

    @Test
    void theStoredKeyIsReusedWithAStableKid() {
        TenantSigningKeys keys = kmsOn();

        String first = keys.signingKey("acme").kid();
        clock.advance(Duration.ofDays(1));
        String second = keys.signingKey("acme").kid();

        assertThat(second).isEqualTo(first);
        assertThat(kms.created).hasSize(1);
    }

    @Test
    void twoPodsCreatingTheFirstKeyAtOnceEndWithOneActiveKey() throws Exception {
        List<String> kids = runConcurrently(() -> kmsOn().signingKey("acme").kid(),
                () -> kmsOn().signingKey("acme").kid());

        assertThat(kids.get(0)).isEqualTo(kids.get(1));
        assertThat(mongo.count(new Query(where("tenantId").is("acme").and("active").is(true)), TenantKey.class))
                .isEqualTo(1);
    }

    @Test
    void callsArrivingWhileTheFirstKmsKeyIsCreatedWaitForItAndCreateNoVersionOfTheirOwn() throws Exception {
        TenantSigningKeys keys = kmsOn();
        kms.holdCreate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<String>> kids = new ArrayList<>();
            kids.add(pool.submit(() -> keys.signingKey("acme").kid()));
            assertThat(kms.createStarted.await(10, TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < 3; i++) {
                kids.add(pool.submit(() -> keys.signingKey("acme").kid()));
            }
            Thread.sleep(300);
            kms.holdCreate.countDown();

            Set<String> distinct = new HashSet<>();
            for (Future<String> kid : kids) {
                distinct.add(kid.get(10, TimeUnit.SECONDS));
            }
            assertThat(distinct).hasSize(1);
            assertThat(kms.created).hasSize(1);
            assertThat(kms.disabled).isEmpty();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void callsWaitingForAFailedFirstKeyFailWithTheirOwnErrorAndCreateNothing() throws Exception {
        TenantSigningKeys keys = kmsOn();
        kms.holdCreate = new CountDownLatch(1);
        kms.failPublicKey = true;
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<String> leader = pool.submit(() -> keys.signingKey("acme").kid());
            assertThat(kms.createStarted.await(10, TimeUnit.SECONDS)).isTrue();
            Future<String> first = pool.submit(() -> keys.signingKey("acme").kid());
            Future<String> second = pool.submit(() -> keys.signingKey("acme").kid());
            Thread.sleep(300);
            kms.holdCreate.countDown();

            Throwable a = catchThrowable(() -> first.get(10, TimeUnit.SECONDS)).getCause();
            Throwable b = catchThrowable(() -> second.get(10, TimeUnit.SECONDS)).getCause();
            assertThatThrownBy(() -> leader.get(10, TimeUnit.SECONDS)).hasRootCauseMessage("KMS unavailable");
            assertThat(a).isInstanceOf(IllegalStateException.class).hasRootCauseMessage("KMS unavailable");
            assertThat(b).isInstanceOf(IllegalStateException.class).isNotSameAs(a);
            assertThat(kms.created).hasSize(1);
            assertThat(mongo.count(new Query(where("tenantId").is("acme")), TenantKey.class)).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aCallInterruptedWhileWaitingForTheFirstKeyFailsAndKeepsItsInterrupt() throws Exception {
        TenantSigningKeys keys = kmsOn();
        kms.holdCreate = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        List<Throwable> failure = new ArrayList<>();
        List<Boolean> interrupted = new ArrayList<>();
        try {
            Future<String> leader = pool.submit(() -> keys.signingKey("acme").kid());
            assertThat(kms.createStarted.await(10, TimeUnit.SECONDS)).isTrue();
            Thread waiter = Thread.ofPlatform().start(() -> {
                try {
                    keys.signingKey("acme");
                } catch (RuntimeException e) {
                    failure.add(e);
                    interrupted.add(Thread.currentThread().isInterrupted());
                }
            });
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (waiter.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            waiter.interrupt();
            waiter.join(10_000);
            kms.holdCreate.countDown();
            leader.get(10, TimeUnit.SECONDS);

            assertThat(failure).singleElement().isInstanceOf(IllegalStateException.class)
                    .extracting(Throwable::getMessage).asString().contains("Interrupted");
            assertThat(interrupted).containsExactly(true);
            assertThat(kms.created).hasSize(1);
        } finally {
            kms.holdCreate.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void aFirstKeyCreatedByAnotherCallIsReusedNotCreatedAgain() {
        TenantSigningKeys keys = kmsOn();
        String first = keys.signingKey("acme").kid();

        String second = keys.signingKey("acme").kid();

        assertThat(second).isEqualTo(first);
        assertThat(kms.created).hasSize(1);
    }

    // --- criterion 4: what JWKS publishes

    @Test
    void publishesActivePendingAndRotatedKeysInGraceButNotRevokedOrExpiredOnes() {
        TenantKey active = storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        TenantKey pending = storedLocal("acme", false, T0);
        pending.setPending(true);
        pending.setActivatesAt(T0.plus(Duration.ofMinutes(2)));
        mongo.save(pending);
        TenantKey inGrace = storedLocal("acme", false, T0.minus(Duration.ofDays(2)));
        inGrace.setRetiredAt(T0.minus(Duration.ofMinutes(19)));
        mongo.save(inGrace);
        TenantKey pastGrace = storedLocal("acme", false, T0.minus(Duration.ofDays(3)));
        pastGrace.setRetiredAt(T0.minus(Duration.ofMinutes(21)));
        mongo.save(pastGrace);
        TenantKey revoked = storedLocal("acme", false, T0.minus(Duration.ofDays(4)));
        TenantKey otherTenant = storedLocal("globex", true, T0);

        JWKSet published = kmsOff().publishedKeys("acme");

        assertThat(published.getKeys()).extracting(JWK::getKeyID)
                .containsExactlyInAnyOrder(active.getKeyId(), pending.getKeyId(), inGrace.getKeyId())
                .doesNotContain(pastGrace.getKeyId(), revoked.getKeyId(), otherTenant.getKeyId());
        assertThat(published.getKeys()).noneMatch(JWK::isPrivate);
    }

    @Test
    void aRotatedKeyLeavesJwksExactlyWhenItsGraceEnds() {
        TenantKey active = storedLocal("acme", true, T0);
        TenantKey rotated = storedLocal("acme", false, T0.minus(Duration.ofDays(1)));
        rotated.setRetiredAt(T0);
        mongo.save(rotated);
        TenantSigningKeys keys = kmsOff();

        clock.advance(Duration.ofMinutes(20).minusSeconds(1));
        assertThat(keys.publishedKeys("acme").getKeyByKeyId(rotated.getKeyId())).isNotNull();
        clock.advance(Duration.ofSeconds(2));
        assertThat(keys.publishedKeys("acme").getKeyByKeyId(rotated.getKeyId())).isNull();
        assertThat(keys.publishedKeys("acme").getKeyByKeyId(active.getKeyId())).isNotNull();
    }

    // --- criteria 5, 7: cutover is a graceful rotation (pre-publish, then sign, then grace)

    @Test
    void cutoverPublishesTheKmsKeyFirstAndSignsWithItOnlyAfterTheLead() {
        TenantKey localKey = storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        TenantSigningKeys keys = kmsOn();

        String firstKid = keys.signingKey("acme").kid();

        assertThat(firstKid).isEqualTo(localKey.getKeyId());
        assertThat(kms.created).hasSize(1);
        TenantKey pending = mongo.findOne(new Query(where("kmsKeyVersion").is(kms.created.getFirst())), TenantKey.class);
        assertThat(pending.isPending()).isTrue();
        assertThat(pending.isActive()).isFalse();
        assertThat(keys.publishedKeys("acme").getKeyByKeyId(pending.getKeyId())).isNotNull();

        clock.advance(Duration.ofMinutes(2).minusSeconds(1));
        assertThat(keys.signingKey("acme").kid()).isEqualTo(localKey.getKeyId());

        clock.advance(Duration.ofSeconds(2));
        assertThat(keys.signingKey("acme").kid()).isEqualTo(pending.getKeyId());

        TenantKey retired = mongo.findById(localKey.getId(), TenantKey.class);
        assertThat(retired.isActive()).isFalse();
        assertThat(retired.getRetiredAt()).isEqualTo(clock.instant());
        assertThat(keys.publishedKeys("acme").getKeyByKeyId(localKey.getKeyId())).isNotNull();
        assertThat(kms.created).hasSize(1);
    }

    @Test
    void aKeyOlderThanTheRotationPeriodIsRotated() {
        kmsOn().signingKey("acme");
        TenantSigningKeys keys = kmsOn();

        clock.advance(Duration.ofDays(90).minusSeconds(1));
        keys.signingKey("acme");
        assertThat(kms.created).hasSize(1);

        clock.advance(Duration.ofSeconds(2));
        keys.signingKey("acme");
        assertThat(kms.created).hasSize(2);
        assertThat(kms.created.get(1)).endsWith("/cryptoKeyVersions/2");
    }

    // --- rollback (KMS off): a new local key signs at once; the KMS key stays published for the grace

    @Test
    void rollbackSignsWithANewLocalKeyAtOnceAndKeepsTheKmsKeyPublishedForTheGrace() {
        TenantKey kmsKey = storedKms("acme", "v-1", true, null);
        TenantSigningKeys off = kmsOff();

        SigningKey key = off.signingKey("acme");

        assertThat(key.kid()).startsWith("kid-").isNotEqualTo(kmsKey.getKeyId());
        assertThat(key.sign("x".getBytes())).isNotEmpty();
        TenantKey retired = mongo.findById(kmsKey.getId(), TenantKey.class);
        assertThat(retired.isActive()).isFalse();
        assertThat(retired.getRetiredAt()).isEqualTo(T0);
        assertThat(onlyActive("acme").getKeyId()).isEqualTo(key.kid());
        assertThat(off.publishedKeys("acme").getKeyByKeyId(kmsKey.getKeyId())).isNotNull();
        clock.advance(Duration.ofMinutes(21));
        assertThat(off.publishedKeys("acme").getKeyByKeyId(kmsKey.getKeyId())).isNull();
        assertThat(off.signingKey("acme").kid()).isEqualTo(key.kid());
    }

    @Test
    void theRollbackKeyIsPublishedBeforeItsFirstSignature() {
        TenantKey kmsKey = storedKms("acme", "v-1", true, null);
        TenantSigningKeys off = kmsOff();

        SigningKey key = off.signingKey("acme");

        assertThat(key.kid()).isNotEqualTo(kmsKey.getKeyId());
        assertThat(off.publishedKeys("acme").getKeyByKeyId(key.kid())).isNotNull();
    }

    @Test
    void rollbackDropsAPendingKmsKeyBeforeItEverSigns() {
        TenantKey localKey = storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        kmsOn().signingKey("acme");
        String pendingKid = mongo.findOne(new Query(where("pending").is(true)), TenantKey.class).getKeyId();
        TenantSigningKeys off = kmsOff();

        off.signingKey("acme");
        clock.advance(Duration.ofMinutes(3));

        assertThat(off.signingKey("acme").kid()).isEqualTo(localKey.getKeyId());
        assertThat(off.publishedKeys("acme").getKeyByKeyId(pendingKid)).isNull();
        assertThat(mongo.count(new Query(where("pending").is(true)), TenantKey.class)).isZero();
    }

    @Test
    void aPendingKmsKeyThatMaturedAfterTheRollbackNeverSignsAndTheLocalKeyStaysActive() {
        TenantKey localKey = storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        kmsOn().signingKey("acme");
        TenantKey pending = mongo.findOne(new Query(where("pending").is(true)), TenantKey.class);
        clock.advance(Duration.ofMinutes(3));
        TenantSigningKeys off = kmsOff();

        String kid = off.signingKey("acme").kid();

        assertThat(kid).isEqualTo(localKey.getKeyId());
        assertThat(onlyActive("acme").getId()).isEqualTo(localKey.getId());
        assertThat(mongo.findById(localKey.getId(), TenantKey.class).getRetiredAt()).isNull();
        TenantKey dropped = mongo.findById(pending.getId(), TenantKey.class);
        assertThat(dropped.isPending()).isFalse();
        assertThat(dropped.isActive()).isFalse();
        assertThat(off.publishedKeys("acme").getKeyByKeyId(pending.getKeyId())).isNull();
        assertThat(mongo.count(new Query(where("tenantId").is("acme")), TenantKey.class)).isEqualTo(2);
        assertThat(kms.signedWith).isEmpty();
    }

    // --- revocation racing a promotion: the revoked key never signs again

    @Test
    void aKeyRevokedWhileItsSuccessorIsPromotedDoesNotSign() {
        TenantKey oldKey = storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        TenantKey pending = storedLocal("acme", false, T0);
        pending.setPending(true);
        pending.setActivatesAt(T0);
        mongo.save(pending);
        MongoTemplate racing = spy(mongo);
        doAnswer(invocation -> {
            Update update = invocation.getArgument(1);
            Document set = (Document) update.getUpdateObject().get("$set");
            if (Boolean.TRUE.equals(set.get("active"))) {
                // the operator revokes every published key of the tenant between our read and the promotion
                mongo.updateMulti(new Query(where("tenantId").is("acme")),
                        new Update().set("active", false).set("pending", false).unset("retiredAt"), TenantKey.class);
            }
            return invocation.callRealMethod();
        }).when(racing).updateFirst(any(Query.class), any(Update.class), eq(TenantKey.class));
        TenantSigningKeys keys = new TenantSigningKeys(racing, local, KmsSigningClient.UNAVAILABLE, props(), tenants,
                serviceClients, clock);

        String kid = keys.signingKey("acme").kid();

        assertThat(kid).isNotIn(oldKey.getKeyId(), pending.getKeyId());
        assertThat(onlyActive("acme").getKeyId()).isEqualTo(kid);
    }

    @Test
    void twoPodsStartingTheSameRotationCreateOneVersion() throws Exception {
        storedLocal("acme", true, T0.minus(Duration.ofDays(1)));

        runConcurrently(() -> kmsOn().signingKey("acme").kid(), () -> kmsOn().signingKey("acme").kid(),
                () -> kmsOn().signingKey("acme").kid());

        assertThat(kms.created).hasSize(1);
        assertThat(mongo.count(new Query(where("pending").is(true)), TenantKey.class)).isEqualTo(1);
    }

    // --- criterion 6: a failed rotation start never stops signing

    @Test
    void aFailedRotationStartKeepsSigningWithTheCurrentKey() {
        TenantKey localKey = storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        kms.failCreate = true;

        SigningKey key = kmsOn().signingKey("acme");

        assertThat(key.kid()).isEqualTo(localKey.getKeyId());
        assertThat(key.sign("x".getBytes())).isNotEmpty();
        assertThat(mongo.count(new Query(where("pending").is(true)), TenantKey.class)).isZero();
    }

    // --- criterion 8: after revocation the replacement signs at once

    @Test
    void afterRevocationANewKmsKeySignsAtOnce() {
        TenantKey revoked = storedLocal("acme", false, T0.minus(Duration.ofDays(1)));

        String kid = kmsOn().signingKey("acme").kid();

        assertThat(kid).isNotEqualTo(revoked.getKeyId());
        assertThat(onlyActive("acme").getKmsKeyVersion()).isEqualTo(kms.created.getFirst());
    }

    @Test
    void aPendingKeyIsPromotedAtOnceWhenThereIsNoActiveKey() {
        TenantKey pending = storedLocal("acme", false, T0);
        pending.setPending(true);
        pending.setActivatesAt(T0.plus(Duration.ofMinutes(2)));
        mongo.save(pending);

        String kid = kmsOff().signingKey("acme").kid();

        assertThat(kid).isEqualTo(pending.getKeyId());
        assertThat(onlyActive("acme").getId()).isEqualTo(pending.getId());
        assertThat(onlyActive("acme").isPending()).isFalse();
        assertThat(mongo.count(new Query(where("tenantId").is("acme")), TenantKey.class)).isOne();
    }

    // --- criterion 9: versions of revoked and expired keys are disabled, never destroyed

    @Test
    void creatingAVersionDisablesRevokedAndExpiredKmsVersionsOnly() {
        TenantKey revoked = storedKms("acme", "v-revoked", false, null);
        TenantKey expired = storedKms("acme", "v-expired", false, T0.minus(Duration.ofMinutes(21)));
        TenantKey inGrace = storedKms("acme", "v-grace", false, T0.minus(Duration.ofMinutes(5)));
        TenantKey otherTenant = storedKms("globex", "v-globex", false, null);

        kmsOn().signingKey("acme");

        assertThat(kms.disabled).containsExactlyInAnyOrder("v-revoked", "v-expired");
        assertThat(mongo.findById(revoked.getId(), TenantKey.class).getKmsDisabledAt()).isEqualTo(T0);
        assertThat(mongo.findById(expired.getId(), TenantKey.class).getKmsDisabledAt()).isEqualTo(T0);
        assertThat(mongo.findById(inGrace.getId(), TenantKey.class).getKmsDisabledAt()).isNull();
        assertThat(mongo.findById(otherTenant.getId(), TenantKey.class).getKmsDisabledAt()).isNull();
    }

    @Test
    void anAlreadyDisabledVersionIsNotDisabledAgain() {
        TenantKey revoked = storedKms("acme", "v-revoked", false, null);
        revoked.setKmsDisabledAt(T0.minus(Duration.ofDays(1)));
        mongo.save(revoked);

        kmsOn().signingKey("acme");

        assertThat(kms.disabled).isEmpty();
    }

    @Test
    void aVersionThatCouldNotBeDisabledIsDisabledOnTheNextVersion() {
        TenantKey revoked = storedKms("acme", "v-revoked", false, null);
        kms.failDisable = true;

        kmsOn().signingKey("acme");

        assertThat(mongo.findById(revoked.getId(), TenantKey.class).getKmsDisabledAt()).isNull();
        kms.failDisable = false;
        mongo.updateMulti(new Query(where("tenantId").is("acme").and("active").is(true)),
                new Update().set("active", false), TenantKey.class);
        kmsOn().signingKey("acme");
        assertThat(kms.disabled).contains("v-revoked");
        assertThat(mongo.findById(revoked.getId(), TenantKey.class).getKmsDisabledAt()).isEqualTo(T0);
    }

    // --- criteria 4, 5, 12 end to end: a token signed before the cutover verifies until the old key's grace ends

    @Test
    void aTokenSignedBeforeTheCutoverVerifiesDuringGraceAndNotAfter() {
        storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        TenantSigningKeys keys = kmsOn();
        TenantJwtEncoder encoder = new TenantJwtEncoder(keys, () -> "acme");
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256,
                (selector, ctx) -> selector.select(keys.publishedKeys("acme"))));
        JwtDecoder decoder = new NimbusJwtDecoder(processor);

        String oldToken = encoder.encode(tokenParameters()).getTokenValue();
        clock.advance(Duration.ofMinutes(2).plusSeconds(1));
        String newToken = encoder.encode(tokenParameters()).getTokenValue();

        assertThat(decoder.decode(oldToken).getSubject()).isEqualTo("user-1");
        assertThat(decoder.decode(newToken).getSubject()).isEqualTo("user-1");
        assertThat(kms.signedWith).hasSize(1);

        clock.advance(Duration.ofMinutes(21));
        assertThatThrownBy(() -> decoder.decode(oldToken))
                .isInstanceOf(JwtException.class);
    }

    private static JwtEncoderParameters tokenParameters() {
        // far-future expiry: this test is about the key, not the token lifetime
        Instant now = Instant.now();
        return JwtEncoderParameters.from(
                org.springframework.security.oauth2.jwt.JwsHeader
                        .with(SignatureAlgorithm.RS256).build(),
                JwtClaimsSet.builder()
                        .subject("user-1").issuedAt(now).expiresAt(now.plus(Duration.ofDays(1))).build());
    }

    // --- review of PR 3416: no leaked KMS version, no write per token, rotation off the request thread

    @Test
    void aVersionWhosePublicKeyCannotBeReadIsDisabledAndTheCurrentKeyKeepsSigning() {
        TenantKey localKey = storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        kms.failPublicKey = true;

        String kid = kmsOn().signingKey("acme").kid();

        assertThat(kid).isEqualTo(localKey.getKeyId());
        assertThat(kms.created).hasSize(1);
        assertThat(kms.disabled).containsExactlyElementsOf(kms.created);
        assertThat(mongo.count(new Query(where("pending").is(true)), TenantKey.class)).isZero();
    }

    @Test
    void aVersionWhosePendingKeyCannotBeStoredIsDisabled() {
        TenantKey localKey = storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        MongoTemplate failing = spy(mongo);
        doThrow(new IllegalStateException("mongo down")).when(failing).insert(argThat((TenantKey key) -> key.isPending()));
        SigningProperties props = props();
        props.getKms().setEnabled(true);
        props.setKmsKeyTemplate(TEMPLATE);

        String kid = new TenantSigningKeys(failing, local, kms, props, tenants, serviceClients, clock)
                .signingKey("acme").kid();

        assertThat(kid).isEqualTo(localKey.getKeyId());
        assertThat(kms.created).hasSize(1);
        assertThat(kms.disabled).containsExactlyElementsOf(kms.created);
    }

    @Test
    void signingWithTheCurrentKeyWritesNothing() {
        storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        MongoTemplate watched = spy(mongo);

        new TenantSigningKeys(watched, local, KmsSigningClient.UNAVAILABLE, props(), tenants, serviceClients, clock)
                .signingKey("acme");

        verify(watched, never()).updateMulti(any(Query.class), any(Update.class), eq(TenantKey.class));
        verify(watched, never()).updateFirst(any(Query.class), any(Update.class), eq(TenantKey.class));
        verify(watched, never()).insert(any(TenantKey.class));
    }

    @Test
    void aDueRotationStartsAfterTheTokenIsSignedWithTheCurrentKey() {
        TenantKey localKey = storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        List<Runnable> queued = new ArrayList<>();
        Executor later = queued::add;
        SigningProperties props = props();
        props.getKms().setEnabled(true);
        props.setKmsKeyTemplate(TEMPLATE);
        TenantSigningKeys keys = new TenantSigningKeys(mongo, local, kms, props, tenants, serviceClients, clock, later);

        String kid = keys.signingKey("acme").kid();

        assertThat(kid).isEqualTo(localKey.getKeyId());
        assertThat(kms.created).isEmpty();
        assertThat(queued).hasSize(1);
        queued.getFirst().run();
        assertThat(kms.created).hasSize(1);
        assertThat(mongo.count(new Query(where("pending").is(true)), TenantKey.class)).isOne();
    }

    // --- review of 2026-12-14

    @Test
    void withTheSwitchOffALocalKeyOlderThanTheRotationPeriodKeepsSigningAndNothingIsWritten() {
        TenantKey localKey = storedLocal("acme", true, T0.minus(Duration.ofDays(400)));
        MongoTemplate watched = spy(mongo);

        String kid = new TenantSigningKeys(watched, local, KmsSigningClient.UNAVAILABLE, props(), tenants,
                serviceClients, clock).signingKey("acme").kid();

        assertThat(kid).isEqualTo(localKey.getKeyId());
        verify(watched, never()).updateFirst(any(Query.class), any(Update.class), eq(TenantKey.class));
        verify(watched, never()).insert(any(TenantKey.class));
        assertThat(mongo.count(new Query(where("tenantId").is("acme")), TenantKey.class)).isOne();
    }

    @Test
    void jwksOfATenantWithoutKeysIsEmptyAndCreatesNoKey() {
        JWKSet published = kmsOn().publishedKeys("acme");

        assertThat(published.getKeys()).isEmpty();
        assertThat(mongo.count(new Query(), TenantKey.class)).isZero();
        assertThat(kms.created).isEmpty();
    }

    @Test
    void aRollbackPromotesAStoredLocalPendingKeyInsteadOfCreatingAnother() {
        TenantKey kmsKey = storedKms("acme", "v-1", true, null);
        TenantKey pending = storedLocal("acme", false, T0);
        pending.setPending(true);
        pending.setActivatesAt(T0.plus(Duration.ofMinutes(2)));
        mongo.save(pending);

        String kid = kmsOff().signingKey("acme").kid();

        assertThat(kid).isEqualTo(pending.getKeyId());
        assertThat(onlyActive("acme").getId()).isEqualTo(pending.getId());
        assertThat(mongo.findById(kmsKey.getId(), TenantKey.class).getRetiredAt()).isEqualTo(T0);
        assertThat(mongo.count(new Query(where("tenantId").is("acme")), TenantKey.class)).isEqualTo(2);
        clock.advance(Duration.ofMinutes(3));
        assertThat(kmsOff().signingKey("acme").kid()).isEqualTo(pending.getKeyId());
        assertThat(mongo.count(new Query(where("tenantId").is("acme")), TenantKey.class)).isEqualTo(2);
    }

    @Test
    void aLostRaceForTheFirstKeyWithoutAWinnerFailsTheTokenAndDisablesItsVersion() {
        MongoTemplate racing = spy(mongo);
        doThrow(new DuplicateKeyException("another pod")).when(racing).insert(any(TenantKey.class));
        SigningProperties props = props();
        props.getKms().setEnabled(true);
        props.setKmsKeyTemplate(TEMPLATE);
        TenantSigningKeys keys = new TenantSigningKeys(racing, local, kms, props, tenants, serviceClients, clock);

        assertThatThrownBy(() -> keys.signingKey("acme")).isInstanceOf(DuplicateKeyException.class);
        assertThat(kms.disabled).containsExactlyElementsOf(kms.created);
    }

    @Test
    void theTenantGetsItsServiceClientBeforeItsFirstKmsVersion() {
        doAnswer(invocation -> {
            assertThat(kms.created).isEmpty();
            return null;
        }).when(serviceClients).ensure("acme");

        kmsOn().signingKey("acme");

        verify(serviceClients).ensure("acme");
        assertThat(kms.created).hasSize(1);
    }

    @Test
    void noKmsVersionIsCreatedWhenTheServiceClientCannotBe() {
        storedLocal("acme", true, T0.minus(Duration.ofDays(1)));
        doThrow(new IllegalStateException("mongo down")).when(serviceClients).ensure("acme");

        String kid = kmsOn().signingKey("acme").kid();

        assertThat(kid).startsWith("kid-");
        assertThat(kms.created).isEmpty();
    }

    @Test
    void localKeysNeedNoServiceClient() {
        kmsOff().signingKey("acme");

        verify(serviceClients, never()).ensure(any());
    }

    // --- helpers

    private TenantSigningKeys kmsOn() {
        SigningProperties props = props();
        props.getKms().setEnabled(true);
        props.setKmsKeyTemplate(TEMPLATE);
        return new TenantSigningKeys(mongo, local, kms, props, tenants, serviceClients, clock);
    }

    private TenantSigningKeys kmsOff() {
        return new TenantSigningKeys(mongo, local, KmsSigningClient.UNAVAILABLE, props(), tenants, serviceClients, clock);
    }

    private static SigningProperties props() {
        return new SigningProperties();
    }

    private static String keyName(String tenantId) {
        return TEMPLATE.replace("{tenantId}", tenantId);
    }

    private TenantKey storedLocal(String tenantId, boolean active, Instant createdAt) {
        TenantKey doc = localDoc(tenantId, generator.generate(), active);
        doc.setPrivateEncrypted(encryption.encrypt(doc.getPrivateEncrypted(), signingContext(tenantId)));
        doc.setCreatedAt(createdAt);
        mongo.insert(doc);
        return doc;
    }

    private TenantKey storedKms(String tenantId, String version, boolean active, Instant retiredAt) {
        TenantKey doc = localDoc(tenantId, generator.generate(), active);
        doc.setPrivateEncrypted(null);
        doc.setKmsKeyVersion(version);
        doc.setRetiredAt(retiredAt);
        doc.setCreatedAt(T0.minus(Duration.ofDays(1)));
        mongo.insert(doc);
        return doc;
    }

    private static TenantKey localDoc(String tenantId, AuthenticationKeyPair pair, boolean active) {
        TenantKey doc = new TenantKey();
        doc.setId(UUID.randomUUID().toString());
        doc.setTenantId(tenantId);
        doc.setKeyId(pair.kid());
        doc.setPublicPem(pair.publicPem());
        doc.setPrivateEncrypted(pair.privatePem());
        doc.setActive(active);
        return doc;
    }

    private TenantKey onlyKey(String tenantId) {
        List<TenantKey> keys = mongo.find(new Query(where("tenantId").is(tenantId)), TenantKey.class);
        assertThat(keys).hasSize(1);
        return keys.getFirst();
    }

    private TenantKey onlyActive(String tenantId) {
        return mongo.findOne(new Query(where("tenantId").is(tenantId).and("active").is(true)), TenantKey.class);
    }

    private static EncryptionContext signingContext(String tenantId) {
        return EncryptionContext.forTenant(tenantId, SecretPurpose.TENANT_SIGNING_KEY);
    }

    private static KeyGeneratorProperties generatorProps() {
        KeyGeneratorProperties props = new KeyGeneratorProperties();
        props.setSecureRandomAlgorithm("SHA1PRNG");
        return props;
    }

    @SafeVarargs
    private static List<String> runConcurrently(Callable<String>... pods) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(pods.length);
        try {
            return pool.invokeAll(List.of(pods)).stream().map(f -> {
                try {
                    return f.get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).toList();
        } finally {
            pool.shutdownNow();
        }
    }
}
