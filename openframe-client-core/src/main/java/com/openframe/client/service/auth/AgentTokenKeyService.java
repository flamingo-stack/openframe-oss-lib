package com.openframe.client.service.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.document.agent.AgentTokenKey;
import com.openframe.data.repository.agent.AgentTokenKeyRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.jwt.AgentTokenProperties;
import com.openframe.security.jwt.RsaPems;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.stereotype.Service;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static com.openframe.core.crypto.service.SecretPurpose.AGENT_TOKEN_SIGNING_KEY;

@Slf4j
@Service
public class AgentTokenKeyService {

    private static final String STORED_KEY_NOT_READ = "Stored agent token key %s cannot be read";

    private final AgentTokenKeyRepository keyRepository;
    private final EncryptionService encryptionService;
    private final TenantIdProvider tenantIdProvider;
    private final AgentTokenKeyGenerator keyGenerator;
    private final Cache<String, RSAKey> signingKeys;

    public AgentTokenKeyService(AgentTokenKeyRepository keyRepository,
                                EncryptionService encryptionService,
                                TenantIdProvider tenantIdProvider,
                                AgentTokenKeyGenerator keyGenerator,
                                AgentTokenProperties properties) {
        AgentTokenProperties.SigningKey settings = properties.getSigningKey();
        Duration signingKeyCacheTtl = settings.getCacheTtl();
        this.keyRepository = keyRepository;
        this.encryptionService = encryptionService;
        this.tenantIdProvider = tenantIdProvider;
        this.keyGenerator = keyGenerator;
        this.signingKeys = Caffeine.newBuilder()
                .expireAfterWrite(signingKeyCacheTtl)
                .build();
    }

    public RSAKey signingKey() {
        String tenantId = tenantIdProvider.getTenantId();
        return signingKeys.get(tenantId, this::storedOrNewKey);
    }

    public RSAPublicKey verificationKey(String keyId) {
        String tenantId = tenantIdProvider.getTenantId();
        RSAKey heldInMemory = signingKeys.getIfPresent(tenantId);
        if (isKeyNamed(keyId, heldInMemory)) {
            return publicPartOf(heldInMemory);
        }
        return keyRepository.findByTenantIdAndKeyIdAndActiveTrue(tenantId, keyId)
                .map(AgentTokenKeyService::publicKeyOf)
                .orElseThrow(() -> new BadJwtException("Unknown signing key"));
    }

    private static boolean isKeyNamed(String keyId, RSAKey candidate) {
        return candidate != null && candidate.getKeyID().equals(keyId);
    }

    private RSAKey storedOrNewKey(String tenantId) {
        return keyRepository.findFirstByTenantIdAndActiveTrue(tenantId)
                .map(stored -> signingKeyOf(tenantId, stored))
                .orElseGet(() -> newKey(tenantId));
    }

    private RSAKey newKey(String tenantId) {
        RSAKey generated = keyGenerator.generate();
        AgentTokenKey document = documentOf(tenantId, generated);
        try {
            keyRepository.save(document);
            log.info("Agent token signing key {} created for tenant {}", generated.getKeyID(), tenantId);
            return generated;
        } catch (DuplicateKeyException alreadyStored) {
            return keyRepository.findFirstByTenantIdAndActiveTrue(tenantId)
                    .map(winner -> signingKeyOf(tenantId, winner))
                    .orElseThrow(() -> alreadyStored);
        }
    }

    private AgentTokenKey documentOf(String tenantId, RSAKey key) {
        RSAPublicKey publicKey = publicPartOf(key);
        RSAPrivateKey privateKey = privatePartOf(key);
        String privatePem = RsaPems.pem(privateKey);
        EncryptionContext context = EncryptionContext.forTenant(tenantId, AGENT_TOKEN_SIGNING_KEY);
        String privateEncrypted = encryptionService.encrypt(privatePem, context);
        String publicPem = RsaPems.pem(publicKey);
        String id = UUID.randomUUID().toString();
        String keyId = key.getKeyID();
        Instant now = Instant.now();

        return AgentTokenKey.builder()
                .id(id)
                .tenantId(tenantId)
                .keyId(keyId)
                .publicPem(publicPem)
                .privateEncrypted(privateEncrypted)
                .active(true)
                .createdAt(now)
                .build();
    }

    private RSAKey signingKeyOf(String tenantId, AgentTokenKey stored) {
        EncryptionContext context = EncryptionContext.forTenant(tenantId, AGENT_TOKEN_SIGNING_KEY);
        String privateEncrypted = stored.getPrivateEncrypted();
        String privatePem = encryptionService.decrypt(privateEncrypted, context);
        RSAPrivateKey privateKey = privateKeyOf(stored, privatePem);
        RSAPublicKey publicKey = publicKeyOf(stored);
        String keyId = stored.getKeyId();
        return new RSAKey.Builder(publicKey)
                .privateKey(privateKey)
                .keyID(keyId)
                .build();
    }

    private static RSAPublicKey publicKeyOf(AgentTokenKey stored) {
        String publicPem = stored.getPublicPem();
        try {
            return RsaPems.publicKey(publicPem);
        } catch (IllegalArgumentException unreadable) {
            throw unreadableStoredKey(stored, unreadable);
        }
    }

    private static RSAPrivateKey privateKeyOf(AgentTokenKey stored, String privatePem) {
        try {
            return RsaPems.privateKey(privatePem);
        } catch (IllegalArgumentException unreadable) {
            throw unreadableStoredKey(stored, unreadable);
        }
    }

    private static IllegalStateException unreadableStoredKey(AgentTokenKey stored, IllegalArgumentException cause) {
        String keyId = stored.getKeyId();
        String message = STORED_KEY_NOT_READ.formatted(keyId);
        return new IllegalStateException(message, cause);
    }

    private static RSAPublicKey publicPartOf(RSAKey key) {
        try {
            return key.toRSAPublicKey();
        } catch (JOSEException e) {
            throw new IllegalStateException("Public part of the agent token signing key not read", e);
        }
    }

    private static RSAPrivateKey privatePartOf(RSAKey key) {
        try {
            return key.toRSAPrivateKey();
        } catch (JOSEException e) {
            throw new IllegalStateException("Private part of the agent token signing key not read", e);
        }
    }
}
