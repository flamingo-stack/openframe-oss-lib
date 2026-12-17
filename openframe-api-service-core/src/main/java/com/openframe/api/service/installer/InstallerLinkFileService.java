package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerLinkNotFoundException;
import com.openframe.core.service.SecretKeyGenerator;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.data.repository.installer.InstallCodeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class InstallerLinkFileService {

    private final InstallCodeRepository installCodeRepository;
    private final InstallerOrganizations installerOrganizations;
    private final InstallerDownloadService installerDownloadService;

    public String mspNameOf(String token) {
        InstallCode installCode = requireLive(token);
        return installCode.getMspName();
    }

    public InstallerDownload file(String token, InstallerPlatform platform) {
        InstallCode installCode = requireLive(token);
        String code = InstallerLinkCode.of(token);
        InstallerDownload download = installerDownloadService.fileFor(code, platform);
        log.info("Installer for {} served from link {} of organization {}", platform.value(), installCode.getId(),
                installCode.getOrganizationId());
        return download;
    }

    private InstallCode requireLive(String token) {
        if (!SecretKeyGenerator.hasKeyShape(token)) {
            throw new InstallerLinkNotFoundException();
        }
        String linkTokenHash = Sha256.hex(token);
        return installCodeRepository.findByLinkTokenHash(linkTokenHash)
                .filter(installCode -> installCode.getRevokedAt() == null)
                .filter(this::hasLiveOrganization)
                .orElseThrow(InstallerLinkNotFoundException::new);
    }

    private boolean hasLiveOrganization(InstallCode installCode) {
        String organizationId = installCode.getOrganizationId();
        return installerOrganizations.exists(organizationId);
    }
}
