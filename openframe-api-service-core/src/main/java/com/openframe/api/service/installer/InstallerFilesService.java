package com.openframe.api.service.installer;

import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.data.repository.installer.InstallCodeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;

import static com.openframe.data.document.audit.AuditAction.INSTALL_FILE_REVOKE_ALL;
import static com.openframe.data.document.audit.AuditDetailKey.REVOKED;

@Service
@RequiredArgsConstructor
@Slf4j
public class InstallerFilesService {

    private final InstallerOrganizations installerOrganizations;
    private final InstallCodeRepository installCodeRepository;

    @Audited(action = INSTALL_FILE_REVOKE_ALL, targetId = "#organizationId", organizationId = "#organizationId",
            compare = false, storeIfUnchanged = true, details = @AuditDetail(key = REVOKED, value = "#result"))
    public long revokeAll(String organizationId) {
        installerOrganizations.requireExisting(organizationId);
        Instant now = Instant.now();
        long revoked = installCodeRepository.revokeAll(organizationId, now);
        log.info("{} installer files revoked for organization {}", revoked, organizationId);
        return revoked;
    }

    public long countActive(String organizationId) {
        installerOrganizations.requireExisting(organizationId);
        return installCodeRepository.countActive(organizationId);
    }
}
