package com.openframe.client.service.validator;

import com.openframe.client.exception.AgentRegistrationSecretValidationErrorException;
import com.openframe.client.exception.AgentRegistrationSecretValidationException;
import com.openframe.client.service.installer.RegistrationTicketService;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.crypto.service.EncryptionContext;
import com.openframe.core.crypto.service.EncryptionService;
import com.openframe.data.document.agent.AgentRegistrationSecret;
import com.openframe.data.repository.agent.AgentRegistrationSecretRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static com.openframe.core.crypto.service.SecretPurpose.AGENT_REGISTRATION_SECRET;
import static org.apache.commons.lang3.StringUtils.isBlank;

@Component
@RequiredArgsConstructor
public class AgentRegistrationSecretValidator {

    private final AgentRegistrationSecretRepository secretRepository;
    private final EncryptionService encryptionService;
    private final TenantIdProvider tenantIdProvider;
    private final RegistrationTicketService registrationTicketService;

    public RegistrationCredential validate(String initialKey) {
        if (isBlank(initialKey)) {
            throw new AgentRegistrationSecretValidationException(ErrorCode.INITIAL_KEY_EMPTY, "Initial key is empty");
        }

        return secretRepository.findByActiveTrue()
                .map(secret -> credentialFor(secret, initialKey))
                .orElseGet(() -> registrationTicketService.requireUsable(initialKey,
                        AgentRegistrationSecretValidator::noActiveSecret));
    }

    private RegistrationCredential credentialFor(AgentRegistrationSecret secret, String initialKey) {
        if (isTenantKey(secret, initialKey)) {
            return new RegistrationCredential.TenantKey(secret.getId());
        }
        return registrationTicketService.requireUsable(initialKey, AgentRegistrationSecretValidator::invalidInitialKey);
    }

    private boolean isTenantKey(AgentRegistrationSecret secret, String initialKey) {
        String tenantId = tenantIdProvider.getTenantId();
        EncryptionContext context = EncryptionContext.forTenant(tenantId, AGENT_REGISTRATION_SECRET);
        String storedSecretKey = secret.getSecretKey();
        String decryptedSecretKey = encryptionService.decrypt(storedSecretKey, context);
        return MessageDigest.isEqual(
                decryptedSecretKey.getBytes(StandardCharsets.UTF_8),
                initialKey.getBytes(StandardCharsets.UTF_8));
    }

    private static RuntimeException noActiveSecret() {
        return new AgentRegistrationSecretValidationErrorException("No active agent secret found");
    }

    private static RuntimeException invalidInitialKey() {
        return new AgentRegistrationSecretValidationException(ErrorCode.INITIAL_KEY_INVALID, "Invalid initial key");
    }

}

