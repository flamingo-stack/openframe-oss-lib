package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerFileUnavailableException;
import com.openframe.api.exception.InstallerLinkEmailUnavailableException;
import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.core.service.SecretKeyGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
@Slf4j
public class InstallerLinkService {

    private static final String LINK_PREFIX = "https://";
    private static final String LINK_PATH = "/install/?token=";

    private final InstallerOrganizations installerOrganizations;
    private final InstallerMspName installerMspName;
    private final TenantDomainService tenantDomainService;
    private final SecretKeyGenerator secretKeyGenerator;
    private final InstallCodeService installCodeService;

    public InstallerLink create(String organizationId, String email, String userId) {
        if (StringUtils.hasText(email)) {
            throw new InstallerLinkEmailUnavailableException();
        }
        installerOrganizations.requireExisting(organizationId);
        String mspName = installerMspName.requireAllowed();
        String tenantHost = requireTenantHost();
        String token = secretKeyGenerator.generate();
        String link = LINK_PREFIX + tenantHost + LINK_PATH + token;
        NewInstallerLink newLink = NewInstallerLink.builder()
                .organizationId(organizationId)
                .userId(userId)
                .mspName(mspName)
                .token(token)
                .build();
        installCodeService.issueForLink(newLink);
        return InstallerLink.builder()
                .link(link)
                .build();
    }

    private String requireTenantHost() {
        String tenantDomain = tenantDomainService.getTenantDomain();
        if (!InstallerHosts.isHostName(tenantDomain)) {
            log.error("Installer link not created, the tenant domain is not a host name");
            throw new InstallerFileUnavailableException();
        }
        return tenantDomain;
    }
}
