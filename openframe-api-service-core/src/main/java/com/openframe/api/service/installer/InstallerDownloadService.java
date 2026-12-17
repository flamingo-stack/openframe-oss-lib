package com.openframe.api.service.installer;

import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.data.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Locale;

@Service
@RequiredArgsConstructor
public class InstallerDownloadService {

    private static final String FILE_NAME_PREFIX = "OpenFrame-Setup_";
    private static final String FILE_NAME_SEPARATOR = "_";
    private static final char DOMAIN_LABEL_SEPARATOR = '.';

    private final OrganizationService organizationService;
    private final InstallerMspName installerMspName;
    private final InstallerFileSource installerFileSource;
    private final TenantDomainService tenantDomainService;
    private final InstallCodeService installCodeService;

    public InstallerDownload download(String organizationId, InstallerPlatform platform, String userId) {
        requireOrganization(organizationId);
        String mspName = installerMspName.requireAllowed();
        byte[] content = installerFileSource.file(platform);
        String slug = tenantSlug();

        IssuedInstallCode issued = installCodeService.issue(organizationId, platform, userId, mspName);
        return named(content, slug, issued.getCode(), platform);
    }

    public InstallerDownload fileFor(String code, InstallerPlatform platform) {
        byte[] content = installerFileSource.file(platform);
        String slug = tenantSlug();
        return named(content, slug, code, platform);
    }

    private void requireOrganization(String organizationId) {
        if (organizationService.getOrganizationByOrganizationId(organizationId).isEmpty()) {
            throw new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found");
        }
    }

    private String tenantSlug() {
        String tenantDomain = tenantDomainService.getTenantDomain();
        return firstLabelOf(tenantDomain);
    }

    private static InstallerDownload named(byte[] content, String slug, String code, InstallerPlatform platform) {
        String fileName = FILE_NAME_PREFIX + slug + FILE_NAME_SEPARATOR + code + platform.fileExtension();
        return InstallerDownload.builder()
                .fileName(fileName)
                .content(content)
                .build();
    }

    private static String firstLabelOf(String domain) {
        int labelEnd = domain.indexOf(DOMAIN_LABEL_SEPARATOR);
        String label = labelEnd < 0 ? domain : domain.substring(0, labelEnd);
        return label.toLowerCase(Locale.ROOT);
    }
}
