package com.openframe.api.service.installer;

import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.audit.Audited;
import com.openframe.data.document.installer.InstallerPlatform;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Locale;

import static com.openframe.data.document.audit.AuditAction.INSTALL_CODE_CREATE;

@Service
@RequiredArgsConstructor
public class InstallerDownloadService {

    private static final String FILE_NAME_PREFIX = "OpenFrame-Setup_";
    private static final String FILE_NAME_SEPARATOR = "_";
    private static final char DOMAIN_LABEL_SEPARATOR = '.';

    private final InstallerOrganizations installerOrganizations;
    private final InstallerMspName installerMspName;
    private final InstallerFileSource installerFileSource;
    private final TenantDomainService tenantDomainService;
    private final InstallCodeService installCodeService;

    @Audited(action = INSTALL_CODE_CREATE, targetId = "#result.installCodeId", organizationId = "#organizationId",
            targetName = "#platform.value()")
    public InstallerDownload download(String organizationId, InstallerPlatform platform, String userId) {
        installerOrganizations.requireExisting(organizationId);
        String mspName = installerMspName.requireAllowed();
        byte[] content = installerFileSource.file(platform);
        String slug = tenantSlug();

        IssuedInstallCode issued = installCodeService.issue(organizationId, platform, userId, mspName);
        String installCodeId = issued.getInstallCode().getId();
        return named(content, slug, issued.getCode(), platform).installCodeId(installCodeId).build();
    }

    public InstallerDownload fileFor(String code, InstallerPlatform platform) {
        byte[] content = installerFileSource.file(platform);
        String slug = tenantSlug();
        return named(content, slug, code, platform).build();
    }

    private String tenantSlug() {
        String tenantDomain = tenantDomainService.getTenantDomain();
        return firstLabelOf(tenantDomain);
    }

    private static InstallerDownload.InstallerDownloadBuilder named(byte[] content, String slug, String code,
                                                                    InstallerPlatform platform) {
        String fileName = FILE_NAME_PREFIX + slug + FILE_NAME_SEPARATOR + code + platform.fileExtension();
        return InstallerDownload.builder()
                .fileName(fileName)
                .content(content);
    }

    private static String firstLabelOf(String domain) {
        int labelEnd = domain.indexOf(DOMAIN_LABEL_SEPARATOR);
        String label = labelEnd < 0 ? domain : domain.substring(0, labelEnd);
        return label.toLowerCase(Locale.ROOT);
    }
}
