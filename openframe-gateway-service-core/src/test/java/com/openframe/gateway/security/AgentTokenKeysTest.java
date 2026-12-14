package com.openframe.gateway.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.openframe.data.document.agent.AgentTokenKey;
import com.openframe.data.reactive.repository.agent.ReactiveAgentTokenKeyRepository;
import com.openframe.security.jwt.RsaPems;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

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
    private static final RSAKey KEY = newKey(KEY_ID);
    private static final RSAKey OTHER_KEY = newKey(OTHER_KEY_ID);

    @Mock private ReactiveAgentTokenKeyRepository keyRepository;

    @Test
    void of_keyTheTenantHas_thatKeyWithoutItsPrivatePart() throws JOSEException {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, NOT_DURING_THIS_TEST, CACHE_MAX_SIZE);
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
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, NOT_DURING_THIS_TEST, CACHE_MAX_SIZE);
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
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, NOT_DURING_THIS_TEST, CACHE_MAX_SIZE);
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
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, AT_ONCE, CACHE_MAX_SIZE);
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
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, NOT_DURING_THIS_TEST, CACHE_MAX_SIZE);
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
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, AT_ONCE, CACHE_MAX_SIZE);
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
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, NOT_DURING_THIS_TEST, CACHE_MAX_SIZE);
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
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, AT_ONCE, CACHE_MAX_SIZE);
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
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, AT_ONCE, CACHE_MAX_SIZE);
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
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, AT_ONCE, NOT_DURING_THIS_TEST, CACHE_MAX_SIZE);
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
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, NOT_DURING_THIS_TEST, CACHE_MAX_SIZE);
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

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void of_tokenNamesNoKey_nothingAndStoreNotRead(String keyId) {
        // setup
        AgentTokenKeys keys = new AgentTokenKeys(keyRepository, CACHE_TTL, AT_ONCE, CACHE_MAX_SIZE);

        // execution
        List<JWK> found = keys.of(TENANT_ID, keyId).collectList().block(TIMEOUT);

        // verifications
        assertThat(found).isEmpty();
        verifyNoInteractions(keyRepository);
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
