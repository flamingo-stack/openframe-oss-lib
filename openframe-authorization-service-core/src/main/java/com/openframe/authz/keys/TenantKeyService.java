package com.openframe.authz.keys;

import com.nimbusds.jose.jwk.RSAKey;
import com.openframe.authz.exception.UnknownTenantException;
import com.openframe.authz.service.tenant.TenantService;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.document.tenant.TenantKey;
import com.openframe.data.repository.tenant.TenantKeyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;

import static java.util.UUID.randomUUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class TenantKeyService {

    private final TenantKeyRepository tenantKeyRepository;
    private final EncryptionService encryptionService;
    private final AuthenticationKeyPairGenerator keyPairGenerator;
    private final TenantService tenantService;

    /**
     * Returns the tenant's active signing key, creating one on first use. A key is created only for a tenant
     * that exists: this backs the public JWK set endpoint, so an unknown or deleted id must not write a key.
     *
     * @throws UnknownTenantException when there is no active key and the tenant does not exist
     */
    public RSAKey getOrCreateActiveKey(String tenantId) {
        TenantKey doc = tenantKeyRepository.findFirstByTenantIdAndActiveTrue(tenantId).orElse(null);
        if (doc == null) {
            if (!tenantService.exists(tenantId)) {
                log.debug("Refusing to create a signing key for unknown tenantId='{}'", tenantId);
                throw new UnknownTenantException(tenantId);
            }
            log.info("No active signing key found for tenantId='{}'. Generating a new key...", tenantId);
            doc = createAndStore(tenantId);
            log.info("Generated new signing key for tenantId='{}' with kid='{}' createdAt='{}'", tenantId, doc.getKeyId(), doc.getCreatedAt());
        } else {
            log.debug("Using active signing key for tenantId='{}' with kid='{}' createdAt='{}'", tenantId, doc.getKeyId(), doc.getCreatedAt());
        }

        RSAPublicKey pub = PemUtil.parsePublicKey(doc.getPublicPem());
        RSAPrivateKey priv = PemUtil.parsePrivateKey(encryptionService.decryptClientSecret(doc.getPrivateEncrypted()));
        return new RSAKey.Builder(pub).privateKey(priv).keyID(doc.getKeyId()).build();
    }

    private TenantKey createAndStore(String tenantId) {
        AuthenticationKeyPair pair = keyPairGenerator.generate();
        String enc = encryptionService.encryptClientSecret(pair.privatePem());
        TenantKey doc = new TenantKey();
        doc.setId(randomUUID().toString());
        doc.setTenantId(tenantId);
        doc.setKeyId(pair.kid());
        doc.setPublicPem(pair.publicPem());
        doc.setPrivateEncrypted(enc);
        doc.setActive(true);
        doc.setCreatedAt(Instant.now());
        tenantKeyRepository.save(doc);
        return doc;
    }
}


