package com.openframe.api.service.installer;

import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.service.SecretKeyGenerator;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.data.repository.installer.InstallCodeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;

import static com.openframe.data.document.audit.AuditAction.INSTALL_LINK_CREATE;
import static com.openframe.data.document.audit.AuditDetailKey.EMAILED;
import static com.openframe.data.document.audit.AuditDetailKey.RECIPIENT;

@Service
@RequiredArgsConstructor
@Slf4j
public class InstallCodeService {

    private final InstallCodeRepository installCodeRepository;
    private final SecretKeyGenerator secretKeyGenerator;

    public IssuedInstallCode issue(String organizationId, InstallerPlatform platform, String userId, String mspName) {
        String code = secretKeyGenerator.generate();
        String codeHash = Sha256.hex(code);
        Instant now = Instant.now();
        InstallCode installCode = new InstallCode();
        installCode.setCodeHash(codeHash);
        installCode.setOrganizationId(organizationId);
        installCode.setCreatedBy(userId);
        installCode.setPlatform(platform.value());
        installCode.setMspName(mspName);
        installCode.setCreatedAt(now);
        InstallCode stored = installCodeRepository.save(installCode);
        log.info("Install code {} created for organization {} by user {}", stored.getId(), organizationId, userId);
        return IssuedInstallCode.builder()
                .code(code)
                .installCode(stored)
                .build();
    }

    @Audited(action = INSTALL_LINK_CREATE, targetId = "#result.id", details = {
            @AuditDetail(key = EMAILED, value = "#link.emailed"),
            @AuditDetail(key = RECIPIENT, value = "#link.recipient")})
    public InstallCode issueForLink(NewInstallerLink link) {
        String token = link.getToken();
        String code = InstallerLinkCode.of(token);
        String codeHash = Sha256.hex(code);
        String linkTokenHash = Sha256.hex(token);
        String organizationId = link.getOrganizationId();
        String userId = link.getUserId();
        String mspName = link.getMspName();
        Instant now = Instant.now();
        InstallCode installCode = new InstallCode();
        installCode.setCodeHash(codeHash);
        installCode.setLinkTokenHash(linkTokenHash);
        installCode.setOrganizationId(organizationId);
        installCode.setCreatedBy(userId);
        installCode.setMspName(mspName);
        installCode.setCreatedAt(now);
        InstallCode stored = installCodeRepository.save(installCode);
        log.info("Installer link {} created for organization {} by user {}, emailed: {}", stored.getId(), organizationId,
                userId, link.isEmailed());
        return stored;
    }
}
