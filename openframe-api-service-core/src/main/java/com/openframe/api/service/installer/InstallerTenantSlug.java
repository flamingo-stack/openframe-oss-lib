package com.openframe.api.service.installer;

import com.openframe.api.service.tenant.TenantDomainService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;

@Component
@RequiredArgsConstructor
public class InstallerTenantSlug {

    private static final char DOMAIN_LABEL_SEPARATOR = '.';

    private final TenantDomainService tenantDomainService;

    public String slug() {
        String tenantDomain = tenantDomainService.getTenantDomain();
        int labelEnd = tenantDomain.indexOf(DOMAIN_LABEL_SEPARATOR);
        String label = labelEnd < 0 ? tenantDomain : tenantDomain.substring(0, labelEnd);
        return label.toLowerCase(Locale.ROOT);
    }
}
