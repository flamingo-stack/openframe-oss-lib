package com.openframe.client.service.auth;

import com.nimbusds.jose.jwk.RSAKey;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.repository.agent.AgentTokenKeyRepository;
import com.openframe.data.service.TenantIdProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.interfaces.RSAPublicKey;
import java.time.Duration;

@Service
public class AgentTokenKeyService {

    private final AgentTokenKeyRepository keyRepository;
    private final EncryptionService encryptionService;
    private final TenantIdProvider tenantIdProvider;
    private final AgentTokenKeyGenerator keyGenerator;
    private final Duration signingKeyCacheTtl;

    public AgentTokenKeyService(AgentTokenKeyRepository keyRepository,
                                EncryptionService encryptionService,
                                TenantIdProvider tenantIdProvider,
                                AgentTokenKeyGenerator keyGenerator,
                                @Value("${openframe.security.agent-token.signing-key.cache-ttl:5m}") Duration signingKeyCacheTtl) {
        this.keyRepository = keyRepository;
        this.encryptionService = encryptionService;
        this.tenantIdProvider = tenantIdProvider;
        this.keyGenerator = keyGenerator;
        this.signingKeyCacheTtl = signingKeyCacheTtl;
    }

    public RSAKey signingKey() {
        throw new UnsupportedOperationException();
    }

    public RSAPublicKey verificationKey(String keyId) {
        throw new UnsupportedOperationException();
    }
}
