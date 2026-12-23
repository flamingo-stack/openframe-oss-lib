package com.openframe.gateway.security;

import com.mongodb.reactivestreams.client.MongoDatabase;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.openframe.data.document.agent.AgentTokenKey;
import com.openframe.data.reactive.repository.agent.ReactiveAgentTokenKeyRepository;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.RsaPems;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.ReactiveMongoDatabaseFactory;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.util.context.Context;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentTokenKeysTest {

    private static final int KEY_SIZE = 2048;
    private static final String TENANT_ID = "tenant-a";
    private static final String OTHER_TENANT_ID = "tenant-b";
    private static final String KEY_ID = "key-1";
    private static final String OTHER_KEY_ID = "key-2";
    private static final String UNKNOWN_KEY_ID = "key-9";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);
    private static final Duration NOT_DURING_THIS_TEST = Duration.ofHours(1);
    private static final Duration AT_ONCE = Duration.ZERO;
    private static final long CACHE_MAX_SIZE = 100L;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration SHORT_READ_TIMEOUT = Duration.ofMillis(50);
    private static final String DATABASE = "database-a";
    private static final String OTHER_DATABASE = "database-b";
    private static final String CALLERS_STORE = "callers-store";
    private static final String CALLERS_DATABASE = "callers-database";
    private static final RSAKey KEY = newKey(KEY_ID);
    private static final RSAKey OTHER_KEY = newKey(OTHER_KEY_ID);

    @Mock private ReactiveAgentTokenKeyRepository keyRepository;
    @Mock private ReactiveMongoDatabaseFactory databaseFactory;
    @Mock private MongoDatabase database;
    @Mock private MongoDatabase otherDatabase;

    @Test
    void of_keyTheTenantHas_thatKeyWithoutItsPrivatePart() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, NOT_DURING_THIS_TEST, READ_TIMEOUT));
        stubDatabase();
        Flux<AgentTokenKey> stored = Flux.just(stored(KEY), stored(OTHER_KEY));
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(stored);

        // execution
        List<JWK> found = keys.of(TENANT_ID, KEY_ID).collectList().block(TIMEOUT);

        // verifications
        assertThat(found).extracting(JWK::getKeyID).containsExactly(KEY_ID);
        assertThat(found).extracting(JWK::isPrivate).containsExactly(false);
        assertThat(found).extracting(JWK::toRSAKey).extracting(RSAKey::getModulus).containsExactly(KEY.getModulus());
    }

    @Test
    void of_keyIdTheTenantDoesNotHave_nothing() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, NOT_DURING_THIS_TEST, READ_TIMEOUT));
        stubDatabase();
        Flux<AgentTokenKey> stored = Flux.just(stored(KEY));
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(stored);

        // execution
        List<JWK> found = keys.of(TENANT_ID, UNKNOWN_KEY_ID).collectList().block(TIMEOUT);

        // verifications
        assertThat(found).isEmpty();
    }

    @Test
    void of_keyIdOfAnotherTenant_nothing() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, NOT_DURING_THIS_TEST, READ_TIMEOUT));
        stubDatabase();
        Flux<AgentTokenKey> storedForTheOwner = Flux.just(stored(KEY));
        Flux<AgentTokenKey> storedForTheOther = Flux.just(stored(OTHER_KEY));
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(storedForTheOwner);
        when(keyRepository.findByTenantIdAndActiveTrue(OTHER_TENANT_ID)).thenReturn(storedForTheOther);

        // execution
        List<JWK> ofTheOwner = keys.of(TENANT_ID, KEY_ID).collectList().block(TIMEOUT);
        List<JWK> ofTheOther = keys.of(OTHER_TENANT_ID, KEY_ID).collectList().block(TIMEOUT);

        // verifications
        assertThat(ofTheOwner).extracting(JWK::getKeyID).containsExactly(KEY_ID);
        assertThat(ofTheOther).isEmpty();
    }

    @Test
    void of_knownKeyAskedTwice_storeReadOnce() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, AT_ONCE, READ_TIMEOUT));
        stubDatabase();
        Flux<AgentTokenKey> stored = Flux.just(stored(KEY));
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(stored);

        // execution
        keys.of(TENANT_ID, KEY_ID).collectList().block(TIMEOUT);
        List<JWK> found = keys.of(TENANT_ID, KEY_ID).collectList().block(TIMEOUT);

        // verifications
        assertThat(found).extracting(JWK::getKeyID).containsExactly(KEY_ID);
        verify(keyRepository).findByTenantIdAndActiveTrue(TENANT_ID);
    }

    @Test
    void of_unknownKeyAskedAgainBeforeTheReloadInterval_storeNotReadAgain() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, NOT_DURING_THIS_TEST, READ_TIMEOUT));
        stubDatabase();
        Flux<AgentTokenKey> stored = Flux.just(stored(KEY));
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(stored);

        // execution
        keys.of(TENANT_ID, UNKNOWN_KEY_ID).collectList().block(TIMEOUT);
        List<JWK> found = keys.of(TENANT_ID, UNKNOWN_KEY_ID).collectList().block(TIMEOUT);

        // verifications
        assertThat(found).isEmpty();
        verify(keyRepository).findByTenantIdAndActiveTrue(TENANT_ID);
    }

    @Test
    void of_unknownKeyAfterTheReloadInterval_storeReadAgainAndAKeyAddedSinceFound() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, AT_ONCE, READ_TIMEOUT));
        stubDatabase();
        Flux<AgentTokenKey> storedAtFirst = Flux.just(stored(KEY));
        Flux<AgentTokenKey> storedLater = Flux.just(stored(KEY), stored(OTHER_KEY));
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID))
                .thenReturn(storedAtFirst)
                .thenReturn(storedLater);

        // execution
        List<JWK> known = keys.of(TENANT_ID, KEY_ID).collectList().block(TIMEOUT);
        List<JWK> addedSince = keys.of(TENANT_ID, OTHER_KEY_ID).collectList().block(TIMEOUT);

        // verifications
        assertThat(known).extracting(JWK::getKeyID).containsExactly(KEY_ID);
        assertThat(addedSince).extracting(JWK::getKeyID).containsExactly(OTHER_KEY_ID);
        verify(keyRepository, times(2)).findByTenantIdAndActiveTrue(TENANT_ID);
    }

    @Test
    void of_storeFails_sameFailurePassedOnAndTheNextCallReadsAgain() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, NOT_DURING_THIS_TEST, READ_TIMEOUT));
        stubDatabase();
        IllegalStateException storeDown = new IllegalStateException("store is down");
        Flux<AgentTokenKey> failing = Flux.error(storeDown);
        Flux<AgentTokenKey> stored = Flux.just(stored(KEY));
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID))
                .thenReturn(failing)
                .thenReturn(stored);
        Flux<JWK> whileTheStoreIsDown = keys.of(TENANT_ID, KEY_ID);

        // execution
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> whileTheStoreIsDown.collectList().block(TIMEOUT));
        List<JWK> found = keys.of(TENANT_ID, KEY_ID).collectList().block(TIMEOUT);

        // verifications
        assertThat(failure).isSameAs(storeDown);
        assertThat(found).extracting(JWK::getKeyID).containsExactly(KEY_ID);
    }

    @Test
    void of_secondRequestWhileTheFirstReadIsRunning_storeReadOnceForBoth() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, AT_ONCE, READ_TIMEOUT));
        stubDatabase();
        Sinks.Many<AgentTokenKey> storeAnswer = Sinks.many().replay().all();
        Flux<AgentTokenKey> stored = storeAnswer.asFlux();
        AgentTokenKey storedKey = stored(KEY);
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(stored);
        CompletableFuture<List<JWK>> first = keys.of(TENANT_ID, KEY_ID).collectList().toFuture();
        CompletableFuture<List<JWK>> second = keys.of(TENANT_ID, KEY_ID).collectList().toFuture();

        // execution
        storeAnswer.tryEmitNext(storedKey);
        storeAnswer.tryEmitComplete();

        // verifications
        assertThat(first).succeedsWithin(TIMEOUT).asInstanceOf(LIST).hasSize(1);
        assertThat(second).succeedsWithin(TIMEOUT).asInstanceOf(LIST).hasSize(1);
        verify(keyRepository).findByTenantIdAndActiveTrue(TENANT_ID);
    }

    @Test
    void of_firstRequestGivenUpWhileTheReadIsRunning_sameReadServesTheNext() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, AT_ONCE, READ_TIMEOUT));
        stubDatabase();
        Sinks.Many<AgentTokenKey> storeAnswer = Sinks.many().replay().all();
        Flux<AgentTokenKey> stored = storeAnswer.asFlux();
        AgentTokenKey storedKey = stored(KEY);
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(stored);
        Disposable givenUp = keys.of(TENANT_ID, KEY_ID).subscribe();

        // execution
        givenUp.dispose();
        storeAnswer.tryEmitNext(storedKey);
        storeAnswer.tryEmitComplete();
        List<JWK> found = keys.of(TENANT_ID, KEY_ID).collectList().block(TIMEOUT);

        // verifications
        assertThat(found).extracting(JWK::getKeyID).containsExactly(KEY_ID);
        verify(keyRepository).findByTenantIdAndActiveTrue(TENANT_ID);
    }

    @Test
    void of_knownKeyAfterTheCacheLifetime_storeReadAgain() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(AT_ONCE, NOT_DURING_THIS_TEST, READ_TIMEOUT));
        stubDatabase();
        Flux<AgentTokenKey> storedAtFirst = Flux.just(stored(KEY));
        Flux<AgentTokenKey> storedLater = Flux.empty();
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID))
                .thenReturn(storedAtFirst)
                .thenReturn(storedLater);

        // execution
        List<JWK> whileActive = keys.of(TENANT_ID, KEY_ID).collectList().block(TIMEOUT);
        List<JWK> onceNoLongerActive = keys.of(TENANT_ID, KEY_ID).collectList().block(TIMEOUT);

        // verifications
        assertThat(whileActive).extracting(JWK::getKeyID).containsExactly(KEY_ID);
        assertThat(onceNoLongerActive).isEmpty();
    }

    @Test
    void of_askedAgainRightWhenTheReadFails_storeReadAgain() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, NOT_DURING_THIS_TEST, READ_TIMEOUT));
        stubDatabase();
        Sinks.Many<AgentTokenKey> failingAnswer = Sinks.many().replay().all();
        Flux<AgentTokenKey> failing = failingAnswer.asFlux();
        Flux<AgentTokenKey> stored = Flux.just(stored(KEY));
        IllegalStateException storeDown = new IllegalStateException("store is down");
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID))
                .thenReturn(failing)
                .thenReturn(stored);
        Flux<JWK> askedAgainOnFailure = keys.of(TENANT_ID, KEY_ID)
                .onErrorResume(failure -> keys.of(TENANT_ID, KEY_ID));
        CompletableFuture<List<JWK>> found = askedAgainOnFailure.collectList().toFuture();

        // execution
        failingAnswer.tryEmitError(storeDown);

        // verifications
        assertThat(found).succeedsWithin(TIMEOUT).asInstanceOf(LIST).hasSize(1);
        verify(keyRepository, times(2)).findByTenantIdAndActiveTrue(TENANT_ID);
    }

    @Test
    void of_callerWithAReactorContext_storeReadWithThatContext() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, NOT_DURING_THIS_TEST, READ_TIMEOUT));
        stubDatabase();
        AgentTokenKey storedKey = stored(KEY);
        Flux<AgentTokenKey> storeOfTheCallersContext =
                Flux.deferContextual(context -> Flux.just(context.<AgentTokenKey>get(CALLERS_STORE)));
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(storeOfTheCallersContext);
        Context callersContext = Context.of(CALLERS_STORE, storedKey);
        Flux<JWK> asked = keys.of(TENANT_ID, KEY_ID).contextWrite(callersContext);

        // execution
        List<JWK> found = asked.collectList().block(TIMEOUT);

        // verifications
        assertThat(found).extracting(JWK::getKeyID).containsExactly(KEY_ID);
    }

    @Test
    void of_sameTenantAskedUnderAnotherDatabase_readForThatDatabaseAndTheFirstAnswerKept() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, NOT_DURING_THIS_TEST, READ_TIMEOUT));
        Mono<MongoDatabase> databaseOfTheCallersContext =
                Mono.deferContextual(context -> Mono.just(context.<MongoDatabase>get(CALLERS_DATABASE)));
        Flux<AgentTokenKey> storedInTheFirst = Flux.just(stored(KEY));
        Flux<AgentTokenKey> storedInTheOther = Flux.empty();
        when(databaseFactory.getMongoDatabase()).thenReturn(databaseOfTheCallersContext);
        when(database.getName()).thenReturn(DATABASE);
        when(otherDatabase.getName()).thenReturn(OTHER_DATABASE);
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID))
                .thenReturn(storedInTheFirst)
                .thenReturn(storedInTheOther);
        Context first = Context.of(CALLERS_DATABASE, database);
        Context other = Context.of(CALLERS_DATABASE, otherDatabase);

        // execution
        List<JWK> inTheFirst = keys.of(TENANT_ID, KEY_ID).contextWrite(first).collectList().block(TIMEOUT);
        List<JWK> inTheOther = keys.of(TENANT_ID, KEY_ID).contextWrite(other).collectList().block(TIMEOUT);
        List<JWK> inTheFirstAgain = keys.of(TENANT_ID, KEY_ID).contextWrite(first).collectList().block(TIMEOUT);

        // verifications
        assertThat(inTheFirst).extracting(JWK::getKeyID).containsExactly(KEY_ID);
        assertThat(inTheOther).isEmpty();
        assertThat(inTheFirstAgain).extracting(JWK::getKeyID).containsExactly(KEY_ID);
        verify(keyRepository, times(2)).findByTenantIdAndActiveTrue(TENANT_ID);
    }

    @Test
    void of_storeDoesNotAnswerInTime_failsAndTheNextCallReadsAgain() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, NOT_DURING_THIS_TEST, SHORT_READ_TIMEOUT));
        stubDatabase();
        Flux<AgentTokenKey> silent = Flux.never();
        Flux<AgentTokenKey> stored = Flux.just(stored(KEY));
        when(keyRepository.findByTenantIdAndActiveTrue(TENANT_ID))
                .thenReturn(silent)
                .thenReturn(stored);

        // execution
        CompletableFuture<List<JWK>> whileTheStoreIsSilent = keys.of(TENANT_ID, KEY_ID).collectList().toFuture();

        // verifications
        assertThat(whileTheStoreIsSilent).failsWithin(TIMEOUT)
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(TimeoutException.class)
                .withMessageContaining("Did not observe any item or terminal signal");
        List<JWK> found = keys.of(TENANT_ID, KEY_ID).collectList().block(TIMEOUT);
        assertThat(found).extracting(JWK::getKeyID).containsExactly(KEY_ID);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void of_tokenNamesNoKey_nothingAndStoreNotRead(String keyId) {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, databaseFactory, settings(CACHE_TTL, AT_ONCE, READ_TIMEOUT));

        // execution
        List<JWK> found = keys.of(TENANT_ID, keyId).collectList().block(TIMEOUT);

        // verifications
        assertThat(found).isEmpty();
        verifyNoInteractions(keyRepository, databaseFactory);
    }

    private static AgentTokenProperties settings(Duration cacheTtl, Duration unknownKeyReloadAfter, Duration readTimeout) {
        AgentTokenProperties properties = new AgentTokenProperties();
        AgentTokenProperties.Keys keys = properties.getKeys();
        keys.setCacheTtl(cacheTtl);
        keys.setUnknownKeyReloadAfter(unknownKeyReloadAfter);
        keys.setCacheMaxSize(CACHE_MAX_SIZE);
        keys.setReadTimeout(readTimeout);
        return properties;
    }

    private void stubDatabase() {
        when(databaseFactory.getMongoDatabase()).thenReturn(Mono.just(database));
        when(database.getName()).thenReturn(DATABASE);
    }

    private static AgentTokenKey stored(RSAKey key) throws JOSEException {
        AgentTokenKey stored = new AgentTokenKey();
        stored.setKeyId(key.getKeyID());
        stored.setPublicPem(RsaPems.pem(key.toRSAPublicKey()));
        stored.setActive(true);
        return stored;
    }

    private static RSAKey newKey(String keyId) {
        try {
            return new RSAKeyGenerator(KEY_SIZE).keyID(keyId).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
