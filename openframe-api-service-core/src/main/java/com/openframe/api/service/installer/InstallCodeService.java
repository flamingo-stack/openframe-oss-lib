package com.openframe.api.service.installer;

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

import static com.openframe.data.document.audit.AuditAction.INSTALL_CODE_CREATE;

@Service
@RequiredArgsConstructor
@Slf4j
public class InstallCodeService {

    private final InstallCodeRepository installCodeRepository;
    private final SecretKeyGenerator secretKeyGenerator;

    @Audited(action = INSTALL_CODE_CREATE, targetId = "#result.installCode.id")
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
}
