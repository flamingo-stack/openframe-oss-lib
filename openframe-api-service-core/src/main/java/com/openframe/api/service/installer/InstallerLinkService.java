package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerFileUnavailableException;
import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.core.service.SecretKeyGenerator;
import com.openframe.data.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
@Slf4j
public class InstallerLinkService {

    private static final String LINK_PREFIX = "https://";
    private static final String LINK_PATH = "/install/";

    private final OrganizationService organizationService;
    private final InstallerMspName installerMspName;
    private final TenantDomainService tenantDomainService;
    private final SecretKeyGenerator secretKeyGenerator;
    private final InstallerLinkRateLimiter installerLinkRateLimiter;
    private final InstallerLinkMailer installerLinkMailer;
    private final InstallCodeService installCodeService;

    public InstallerLink create(String organizationId, String email, String userId) {
        requireOrganization(organizationId);
        String mspName = installerMspName.requireAllowed();
        String tenantHost = requireTenantHost();
        String token = secretKeyGenerator.generate();
        String link = LINK_PREFIX + tenantHost + LINK_PATH + token;
        String recipient = StringUtils.hasText(email) ? email.trim() : null;
        boolean emailed = recipient != null;
        if (emailed) {
            installerLinkRateLimiter.checkEmail();
            installerLinkMailer.send(recipient, link, mspName);
        }
        installCodeService.issueForLink(organizationId, userId, mspName, token, recipient);
        return InstallerLink.builder()
                .link(link)
                .emailed(emailed)
                .build();
    }

    private void requireOrganization(String organizationId) {
        if (organizationService.getOrganizationByOrganizationId(organizationId).isEmpty()) {
            throw new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found");
        }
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
