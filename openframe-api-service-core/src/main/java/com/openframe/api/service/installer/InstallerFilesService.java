package com.openframe.api.service.installer;

import com.openframe.audit.Audited;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.repository.installer.InstallCodeRepository;
import com.openframe.data.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;

import static com.openframe.data.document.audit.AuditAction.INSTALL_FILE_REVOKE_ALL;

@Service
@RequiredArgsConstructor
@Slf4j
public class InstallerFilesService {

    private final OrganizationService organizationService;
    private final InstallCodeRepository installCodeRepository;

    @Audited(action = INSTALL_FILE_REVOKE_ALL, targetId = "#organizationId", organizationId = "#organizationId",
            compare = false, storeIfUnchanged = true, details = "revoked=#result")
    public long revokeAll(String organizationId) {
        requireOrganization(organizationId);
        Instant now = Instant.now();
        long revoked = installCodeRepository.revokeAll(organizationId, now);
        log.info("{} installer files revoked for organization {}", revoked, organizationId);
        return revoked;
    }

    public long countActive(String organizationId) {
        requireOrganization(organizationId);
        return installCodeRepository.countActive(organizationId);
    }

    private void requireOrganization(String organizationId) {
        if (organizationService.getOrganizationByOrganizationId(organizationId).isEmpty()) {
            throw new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found");
        }
    }
}
