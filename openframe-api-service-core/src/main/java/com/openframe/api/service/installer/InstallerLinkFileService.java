package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerLinkNotFoundException;
import com.openframe.core.service.SecretKeyGenerator;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.data.repository.installer.InstallCodeRepository;
import com.openframe.data.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class InstallerLinkFileService {

    private final InstallCodeRepository installCodeRepository;
    private final OrganizationService organizationService;
    private final InstallerDownloadService installerDownloadService;

    public String mspNameOf(String token) {
        InstallCode installCode = requireLive(token);
        return installCode.getMspName();
    }

    public InstallerDownload file(String token, InstallerPlatform platform) {
        requireLive(token);
        String code = InstallerLinkCode.of(token);
        return installerDownloadService.fileFor(code, platform);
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
        return organizationService.getOrganizationByOrganizationId(organizationId).isPresent();
    }
}
