package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.OrganizationLockScreenMessage;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.LockScreenMessage;
import com.openframe.data.repository.mdm.LockScreenMessageRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.util.Optional;
import java.util.Objects;

import static com.openframe.data.document.audit.AuditAction.ORGANIZATION_LOCK_SCREEN_MESSAGE_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.MESSAGE;

@Service
@Validated
@RequiredArgsConstructor
public class LockScreenMessageService {

    static final String DEFAULT_LOCK_SCREEN_MESSAGE =
            "This device was locked by your IT provider. Contact them for the BitLocker recovery key to unlock it.";
    static final String CHANGED_MEANWHILE =
            "The lock screen message changed while you were saving. Reload it and try again.";

    private final LockScreenMessageRepository lockScreenMessageRepository;
    private final OrganizationRepository organizationRepository;
    private final TenantIdProvider tenantIdProvider;

    public OrganizationLockScreenMessage getLockScreenMessage(@NotBlank String organizationId) {
        requireOrganization(organizationId);
        return view(savedOrUnset(organizationId));
    }

    @Audited(action = ORGANIZATION_LOCK_SCREEN_MESSAGE_UPDATE, targetId = "#organizationId", compare = false,
            storeIfUnchanged = true,
            details = @AuditDetail(key = MESSAGE, value = "#message?.isBlank() == false ? #message : ''"))
    public OrganizationLockScreenMessage setLockScreenMessage(@NotBlank String organizationId, String message,
                                                              @NotBlank String updatedBy) {
        Optional<String> text = LockScreenMessageText.of(message);
        requireOrganization(organizationId);
        LockScreenMessage lockScreenMessage = savedOrUnset(organizationId);
        lockScreenMessage.setMessage(text.orElse(null));
        lockScreenMessage.setUpdatedBy(updatedBy);
        lockScreenMessage.setUpdatedAt(Instant.now());
        try {
            return view(lockScreenMessageRepository.save(lockScreenMessage));
        } catch (OptimisticLockingFailureException | DuplicateKeyException concurrentSave) {
            throw new ConflictException(CHANGED_MEANWHILE);
        }
    }

    public String lockScreenMessageOf(@NotNull Machine machine) {
        String organizationId = machine.getOrganizationId();
        if (organizationId == null) {
            return DEFAULT_LOCK_SCREEN_MESSAGE;
        }
        String message = lockScreenMessageRepository.findByOrganizationId(organizationId)
                .map(LockScreenMessage::getMessage)
                .orElse(null);
        return effective(message);
    }

    private LockScreenMessage savedOrUnset(String organizationId) {
        return lockScreenMessageRepository.findByOrganizationId(organizationId)
                .orElseGet(() -> LockScreenMessage.builder()
                        .tenantId(tenantIdProvider.getTenantId())
                        .organizationId(organizationId)
                        .build());
    }

    private void requireOrganization(String organizationId) {
        boolean present = organizationRepository.findByOrganizationId(organizationId)
                .filter(organization -> !organization.isDeleted())
                .isPresent();
        if (!present) {
            throw new NotFoundException("Organization not found: " + organizationId);
        }
    }

    private static OrganizationLockScreenMessage view(LockScreenMessage lockScreenMessage) {
        String message = lockScreenMessage.getMessage();
        return OrganizationLockScreenMessage.builder()
                .organizationId(lockScreenMessage.getOrganizationId())
                .message(message)
                .effectiveMessage(effective(message))
                .updatedBy(lockScreenMessage.getUpdatedBy())
                .updatedAt(lockScreenMessage.getUpdatedAt())
                .build();
    }

    private static String effective(String message) {
        return Objects.requireNonNullElse(message, DEFAULT_LOCK_SCREEN_MESSAGE);
    }
}
