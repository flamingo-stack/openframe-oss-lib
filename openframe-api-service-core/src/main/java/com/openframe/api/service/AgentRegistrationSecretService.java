package com.openframe.api.service;

import com.openframe.api.dto.AgentRegistrationSecretResponse;
import com.openframe.api.exception.AgentRegistrationSecretNotFoundException;
import com.openframe.api.service.ApiServiceAudit.SecretRotation;
import com.openframe.api.service.processor.AgentRegistrationSecretProcessor;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.service.SecretKeyGenerator;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.document.agent.AgentRegistrationSecret;
import com.openframe.data.repository.agent.AgentRegistrationSecretRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

import static com.openframe.data.document.audit.AuditAction.AGENT_REGISTRATION_SECRET_VIEW;

import static com.openframe.core.crypto.service.SecretPurpose.AGENT_REGISTRATION_SECRET;
import static com.openframe.data.document.audit.AuditDetailKey.SECRET_IDS;

@Slf4j
@Service
@RequiredArgsConstructor
public class AgentRegistrationSecretService {

    private final AgentRegistrationSecretRepository secretRepository;
    private final EncryptionService encryptionService;
    private final SecretKeyGenerator secretGenerator;
    private final AgentRegistrationSecretProcessor secretProcessor;
    private final TenantIdProvider tenantIdProvider;
    private final ApiServiceAudit apiServiceAudit;

    @Audited(action = AGENT_REGISTRATION_SECRET_VIEW, details = @AuditDetail(key = SECRET_IDS, value = "{#result.id}"))
    public AgentRegistrationSecretResponse getActiveSecret() {
        return secretRepository.findByActiveTrue()
                .map(this::toResponse)
                .orElseThrow(() -> new AgentRegistrationSecretNotFoundException(ErrorCode.AGENT_REGISTRATION_SECRET_NOT_FOUND, "Active agent registration secret not found"));
    }

    @Audited(action = AGENT_REGISTRATION_SECRET_VIEW, details = @AuditDetail(key = SECRET_IDS, value = "#result.![id]"))
    public List<AgentRegistrationSecretResponse> getAllSecrets() {
        List<AgentRegistrationSecret> secrets = secretRepository.findAll();
        return secrets.stream()
                .map(this::toResponse)
                .toList();
    }

    public AgentRegistrationSecretResponse generateNewSecret() {
        return apiServiceAudit.rotateRegistrationSecret(this::rotate);
    }

    private AgentRegistrationSecretResponse rotate(SecretRotation rotation) {
        rotation.deactivated(deactivateExisting());
        String newSecretKey = secretGenerator.generate();

        AgentRegistrationSecret newSecret = new AgentRegistrationSecret();
        EncryptionContext context = context();
        String encryptedSecretKey = encryptionService.encrypt(newSecretKey, context);
        newSecret.setSecretKey(encryptedSecretKey);
        newSecret.setCreatedAt(Instant.now());
        newSecret.setActive(true);

        AgentRegistrationSecret savedKey = secretRepository.save(newSecret);
        rotation.saved(savedKey.getId());
        log.info("Generated new agent registration secret with ID: {}", savedKey.getId());

        secretProcessor.postProcessSecretGenerated(savedKey, newSecretKey);

        return AgentRegistrationSecretResponse.builder()
                .id(savedKey.getId())
                .key(newSecretKey)
                .createdAt(savedKey.getCreatedAt())
                .active(savedKey.isActive())
                .build();
    }

    private String deactivateExisting() {
        AgentRegistrationSecret activeSecret = secretRepository.findByActiveTrue()
                .orElseThrow(() -> new AgentRegistrationSecretNotFoundException(ErrorCode.NO_ACTIVE_SECRET_FOUND, "Not found active agent secret"));
        activeSecret.setActive(false);
        secretRepository.save(activeSecret);
        log.info("Deactivated previous key with ID: {}", activeSecret.getId());

        secretProcessor.postProcessSecretDeactivated(activeSecret);
        return activeSecret.getId();
    }

    private AgentRegistrationSecretResponse toResponse(AgentRegistrationSecret secret) {
        EncryptionContext context = context();
        String storedSecretKey = secret.getSecretKey();
        String key = encryptionService.decrypt(storedSecretKey, context);
        return AgentRegistrationSecretResponse.builder()
                .id(secret.getId())
                .key(key)
                .createdAt(secret.getCreatedAt())
                .active(secret.isActive())
                .build();
    }

    private EncryptionContext context() {
        String tenantId = tenantIdProvider.getTenantId();
        return EncryptionContext.forTenant(tenantId, AGENT_REGISTRATION_SECRET);
    }
}
