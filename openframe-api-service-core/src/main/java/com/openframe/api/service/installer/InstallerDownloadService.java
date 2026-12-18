package com.openframe.api.service.installer;

import com.openframe.audit.Audited;
import com.openframe.data.document.installer.InstallerPlatform;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import static com.openframe.data.document.audit.AuditAction.INSTALL_CODE_CREATE;

@Service
@RequiredArgsConstructor
public class InstallerDownloadService {

    private static final String FILE_NAME_PREFIX = "OpenFrame-Setup_";
    private static final String FILE_NAME_SEPARATOR = "_";

    private final InstallerOrganizations installerOrganizations;
    private final InstallerMspName installerMspName;
    private final InstallerFileSource installerFileSource;
    private final InstallerTenantSlug installerTenantSlug;
    private final InstallCodeService installCodeService;

    @Audited(action = INSTALL_CODE_CREATE, targetId = "#result.installCodeId", organizationId = "#organizationId",
            targetName = "#platform.value()")
    public InstallerDownload download(String organizationId, InstallerPlatform platform, String userId) {
        installerOrganizations.requireExisting(organizationId);
        String mspName = installerMspName.requireAllowed();
        byte[] content = installerFileSource.file(platform);
        String slug = installerTenantSlug.slug();

        IssuedInstallCode issued = installCodeService.issue(organizationId, platform, userId, mspName);
        String installCodeId = issued.getInstallCode().getId();
        return named(content, slug, issued.getCode(), platform).installCodeId(installCodeId).build();
    }

    public InstallerDownload fileFor(String code, InstallerPlatform platform) {
        byte[] content = installerFileSource.file(platform);
        String slug = installerTenantSlug.slug();
        return named(content, slug, code, platform).build();
    }

    private static InstallerDownload.InstallerDownloadBuilder named(byte[] content, String slug, String code,
                                                                    InstallerPlatform platform) {
        String fileName = FILE_NAME_PREFIX + slug + FILE_NAME_SEPARATOR + code + platform.fileExtension();
        return InstallerDownload.builder()
                .fileName(fileName)
                .content(content);
    }
}
