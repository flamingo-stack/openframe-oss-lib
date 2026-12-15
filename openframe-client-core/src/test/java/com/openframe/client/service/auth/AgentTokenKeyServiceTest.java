package com.openframe.client.service.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.document.agent.AgentTokenKey;
import com.openframe.data.repository.agent.AgentTokenKeyRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.RsaPems;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.oauth2.jwt.BadJwtException;

import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.util.Optional;

import static com.openframe.core.crypto.service.SecretPurpose.AGENT_TOKEN_SIGNING_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentTokenKeyServiceTest {

    private static final int KEY_SIZE = 2048;
    private static final Duration KEPT_THROUGH_THIS_TEST = Duration.ofHours(1);
    private static final Duration NOT_KEPT = Duration.ZERO;
    private static final String TENANT_ID = "tenant-a";
    private static final String KEY_ID = "key-1";
    private static final String OTHER_KEY_ID = "key-2";
    private static final String UNKNOWN_KEY_ID = "key-9";
    private static final String ENCRYPTED = "encrypted-private-key";
    private static final String OTHER_ENCRYPTED = "encrypted-private-key-2";
    private static final String NOT_A_KEY = "not a key";
    private static final String UNREADABLE_STORED_KEY = "Stored agent token key key-1 cannot be read";
    private static final EncryptionContext CONTEXT = EncryptionContext.forTenant(TENANT_ID, AGENT_TOKEN_SIGNING_KEY);
    private static final RSAKey KEY = newKey(KEY_ID);
    private static final RSAKey OTHER_KEY = newKey(OTHER_KEY_ID);

    @Mock private AgentTokenKeyRepository keyRepository;
    @Mock private EncryptionService encryptionService;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AgentTokenKeyGenerator keyGenerator;
    @Captor private ArgumentCaptor<AgentTokenKey> storedCaptor;

    private AgentTokenKeyService service;

    @BeforeEach
    void setUp() {
        service = new AgentTokenKeyService(keyRepository, encryptionService, tenantIdProvider, keyGenerator, kept(KEPT_THROUGH_THIS_TEST));
    }

    @Test
    void signingKey_activeKeyStored_thatKeyWithItsPrivatePart() throws JOSEException {
        // setup
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(Optional.of(stored));
        when(encryptionService.decrypt(ENCRYPTED, CONTEXT)).thenReturn(privatePem);

        // execution
        RSAKey signingKey = service.signingKey();

        // verifications
        assertThat(signingKey.getKeyID()).isEqualTo(KEY_ID);
        assertThat(signingKey.toRSAPublicKey()).isEqualTo(KEY.toRSAPublicKey());
        assertThat(signingKey.toRSAPrivateKey()).isEqualTo(KEY.toRSAPrivateKey());
        verify(keyRepository, never()).save(stored);
        verifyNoInteractions(keyGenerator);
    }

    @Test
    void signingKey_noKeyYet_generatedEncryptedForTheTenantAndStoredAsActive() throws JOSEException {
        // setup
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        String publicPem = RsaPems.pem(KEY.toRSAPublicKey());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(Optional.empty());
        when(keyGenerator.generate()).thenReturn(KEY);
        when(encryptionService.encrypt(privatePem, CONTEXT)).thenReturn(ENCRYPTED);

        // execution
        RSAKey signingKey = service.signingKey();

        // verifications
        verify(keyRepository).save(storedCaptor.capture());
        AgentTokenKey stored = storedCaptor.getValue();
        assertThat(stored.getId()).isNotBlank();
        assertThat(stored.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(stored.getKeyId()).isEqualTo(KEY_ID);
        assertThat(stored.getPublicPem()).isEqualTo(publicPem);
        assertThat(stored.getPrivateEncrypted()).isEqualTo(ENCRYPTED);
        assertThat(stored.isActive()).isTrue();
        assertThat(stored.getCreatedAt()).isNotNull();
        assertThat(signingKey.getKeyID()).isEqualTo(KEY_ID);
        assertThat(signingKey.toRSAPrivateKey()).isEqualTo(KEY.toRSAPrivateKey());
    }

    @Test
    void signingKey_anotherInstanceStoredAKeyFirst_thatKeyUsed() throws JOSEException {
        // setup
        AgentTokenKey winner = stored(OTHER_KEY, OTHER_ENCRYPTED);
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        String winnerPrivatePem = RsaPems.pem(OTHER_KEY.toRSAPrivateKey());
        DuplicateKeyException alreadyStored = new DuplicateKeyException("agent_token_keys_tenant_active_unique");
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(keyGenerator.generate()).thenReturn(KEY);
        when(encryptionService.encrypt(privatePem, CONTEXT)).thenReturn(ENCRYPTED);
        when(keyRepository.save(any(AgentTokenKey.class))).thenThrow(alreadyStored);
        when(encryptionService.decrypt(OTHER_ENCRYPTED, CONTEXT)).thenReturn(winnerPrivatePem);

        // execution
        RSAKey signingKey = service.signingKey();

        // verifications
        assertThat(signingKey.getKeyID()).isEqualTo(OTHER_KEY_ID);
        assertThat(signingKey.toRSAPrivateKey()).isEqualTo(OTHER_KEY.toRSAPrivateKey());
    }

    @Test
    void signingKey_storeRefusedAndStillNoKey_sameFailureRethrown() throws JOSEException {
        // setup
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        DuplicateKeyException refused = new DuplicateKeyException("agent_token_keys_tenant_key_unique");
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(Optional.empty());
        when(keyGenerator.generate()).thenReturn(KEY);
        when(encryptionService.encrypt(privatePem, CONTEXT)).thenReturn(ENCRYPTED);
        when(keyRepository.save(any(AgentTokenKey.class))).thenThrow(refused);

        // execution
        DuplicateKeyException failure = assertThrows(DuplicateKeyException.class, () -> service.signingKey());

        // verifications
        assertThat(failure).isSameAs(refused);
    }

    @Test
    void signingKey_askedTwice_readAndDecryptedOnce() throws JOSEException {
        // setup
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(Optional.of(stored));
        when(encryptionService.decrypt(ENCRYPTED, CONTEXT)).thenReturn(privatePem);

        // execution
        RSAKey first = service.signingKey();
        RSAKey second = service.signingKey();

        // verifications
        assertThat(second).isSameAs(first);
        verify(keyRepository).findFirstByTenantIdAndActiveTrue(TENANT_ID);
        verify(encryptionService).decrypt(ENCRYPTED, CONTEXT);
    }

    @Test
    void signingKey_askedAgainAfterItsLifetimeInMemory_readAndDecryptedAgain() throws JOSEException {
        // setup
        AgentTokenKeyService forgetful =
                new AgentTokenKeyService(keyRepository, encryptionService, tenantIdProvider, keyGenerator, kept(NOT_KEPT));
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        AgentTokenKey storedLater = stored(OTHER_KEY, OTHER_ENCRYPTED);
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        String laterPrivatePem = RsaPems.pem(OTHER_KEY.toRSAPrivateKey());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID))
                .thenReturn(Optional.of(stored))
                .thenReturn(Optional.of(storedLater));
        when(encryptionService.decrypt(ENCRYPTED, CONTEXT)).thenReturn(privatePem);
        when(encryptionService.decrypt(OTHER_ENCRYPTED, CONTEXT)).thenReturn(laterPrivatePem);

        // execution
        RSAKey first = forgetful.signingKey();
        RSAKey second = forgetful.signingKey();

        // verifications
        assertThat(first.getKeyID()).isEqualTo(KEY_ID);
        assertThat(second.getKeyID()).isEqualTo(OTHER_KEY_ID);
    }

    @Test
    void signingKey_firstAttemptFails_nextCallTriesAgain() throws JOSEException {
        // setup
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        IllegalStateException keyServiceDown = new IllegalStateException("key service is down");
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(Optional.of(stored));
        when(encryptionService.decrypt(ENCRYPTED, CONTEXT))
                .thenThrow(keyServiceDown)
                .thenReturn(privatePem);

        // execution
        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> service.signingKey());
        RSAKey signingKey = service.signingKey();

        // verifications
        assertThat(failure).isSameAs(keyServiceDown);
        assertThat(signingKey.getKeyID()).isEqualTo(KEY_ID);
        verify(encryptionService, times(2)).decrypt(ENCRYPTED, CONTEXT);
    }

    @Test
    void signingKey_storedPublicHalfIsNotAKey_failsAsAFaultOfTheStoredKey() throws JOSEException {
        // setup
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        stored.setPublicPem(NOT_A_KEY);
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(Optional.of(stored));
        when(encryptionService.decrypt(ENCRYPTED, CONTEXT)).thenReturn(privatePem);

        // execution
        IllegalStateException fault = assertThrows(IllegalStateException.class, () -> service.signingKey());

        // verifications
        assertThat(fault).hasMessage(UNREADABLE_STORED_KEY).hasCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void signingKey_decryptedPrivateHalfIsNotAKey_failsAsAFaultOfTheStoredKey() throws JOSEException {
        // setup
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(Optional.of(stored));
        when(encryptionService.decrypt(ENCRYPTED, CONTEXT)).thenReturn(NOT_A_KEY);

        // execution
        IllegalStateException fault = assertThrows(IllegalStateException.class, () -> service.signingKey());

        // verifications
        assertThat(fault).hasMessage(UNREADABLE_STORED_KEY).hasCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void verificationKey_storedPublicHalfIsNotAKey_failsAsAFaultOfTheStoredKey() throws JOSEException {
        // setup
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        stored.setPublicPem(NOT_A_KEY);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findByTenantIdAndKeyIdAndActiveTrue(TENANT_ID, KEY_ID)).thenReturn(Optional.of(stored));

        // execution
        IllegalStateException fault = assertThrows(IllegalStateException.class, () -> service.verificationKey(KEY_ID));

        // verifications
        assertThat(fault).hasMessage(UNREADABLE_STORED_KEY).hasCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void verificationKey_keyOfThisTenant_itsPublicKey() throws JOSEException {
        // setup
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findByTenantIdAndKeyIdAndActiveTrue(TENANT_ID, KEY_ID)).thenReturn(Optional.of(stored));

        // execution
        RSAPublicKey verificationKey = service.verificationKey(KEY_ID);

        // verifications
        assertThat(verificationKey).isEqualTo(KEY.toRSAPublicKey());
        verifyNoInteractions(encryptionService);
    }

    @Test
    void verificationKey_keyIdOfTheSigningKeyHeldInMemory_answeredWithoutAskingTheStore() throws JOSEException {
        // setup
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(Optional.of(stored));
        when(encryptionService.decrypt(ENCRYPTED, CONTEXT)).thenReturn(privatePem);
        service.signingKey();

        // execution
        RSAPublicKey verificationKey = service.verificationKey(KEY_ID);

        // verifications
        assertThat(verificationKey).isEqualTo(KEY.toRSAPublicKey());
        verify(keyRepository, never()).findByTenantIdAndKeyIdAndActiveTrue(TENANT_ID, KEY_ID);
    }

    @Test
    void verificationKey_anotherKeyIdThanTheSigningKeyHeldInMemory_readFromTheStore() throws JOSEException {
        // setup
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        AgentTokenKey other = stored(OTHER_KEY, OTHER_ENCRYPTED);
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(Optional.of(stored));
        when(encryptionService.decrypt(ENCRYPTED, CONTEXT)).thenReturn(privatePem);
        when(keyRepository.findByTenantIdAndKeyIdAndActiveTrue(TENANT_ID, OTHER_KEY_ID)).thenReturn(Optional.of(other));
        service.signingKey();

        // execution
        RSAPublicKey verificationKey = service.verificationKey(OTHER_KEY_ID);

        // verifications
        assertThat(verificationKey).isEqualTo(OTHER_KEY.toRSAPublicKey());
    }

    @Test
    void verificationKey_signingKeyNoLongerHeldInMemory_readFromTheStore() throws JOSEException {
        // setup
        AgentTokenKeyService forgetful =
                new AgentTokenKeyService(keyRepository, encryptionService, tenantIdProvider, keyGenerator, kept(NOT_KEPT));
        AgentTokenKey stored = stored(KEY, ENCRYPTED);
        String privatePem = RsaPems.pem(KEY.toRSAPrivateKey());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findFirstByTenantIdAndActiveTrue(TENANT_ID)).thenReturn(Optional.of(stored));
        when(encryptionService.decrypt(ENCRYPTED, CONTEXT)).thenReturn(privatePem);
        when(keyRepository.findByTenantIdAndKeyIdAndActiveTrue(TENANT_ID, KEY_ID)).thenReturn(Optional.of(stored));
        forgetful.signingKey();

        // execution
        RSAPublicKey verificationKey = forgetful.verificationKey(KEY_ID);

        // verifications
        assertThat(verificationKey).isEqualTo(KEY.toRSAPublicKey());
        verify(keyRepository).findByTenantIdAndKeyIdAndActiveTrue(TENANT_ID, KEY_ID);
    }

    @Test
    void verificationKey_keyIdThisTenantDoesNotHave_refused() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(keyRepository.findByTenantIdAndKeyIdAndActiveTrue(TENANT_ID, UNKNOWN_KEY_ID)).thenReturn(Optional.empty());

        // execution
        BadJwtException refusal = assertThrows(BadJwtException.class, () -> service.verificationKey(UNKNOWN_KEY_ID));

        // verifications
        assertThat(refusal).hasMessage("Unknown signing key");
    }

    private static AgentTokenProperties kept(Duration signingKeyCacheTtl) {
        AgentTokenProperties properties = new AgentTokenProperties();
        properties.getSigningKey().setCacheTtl(signingKeyCacheTtl);
        return properties;
    }

    private static AgentTokenKey stored(RSAKey key, String privateEncrypted) throws JOSEException {
        AgentTokenKey stored = new AgentTokenKey();
        stored.setTenantId(TENANT_ID);
        stored.setKeyId(key.getKeyID());
        stored.setPublicPem(RsaPems.pem(key.toRSAPublicKey()));
        stored.setPrivateEncrypted(privateEncrypted);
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
