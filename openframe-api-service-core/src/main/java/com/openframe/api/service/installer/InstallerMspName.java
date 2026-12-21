package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerNotAvailableException;
import com.openframe.core.installer.InstallerNamePolicy;
import com.openframe.core.installer.InstallerNameVerdict;
import com.openframe.core.validation.TenantName;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.repository.tenant.TenantRepository;
import jakarta.validation.Validator;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class InstallerMspName {

    private final TenantIdProvider tenantIdProvider;
    private final TenantRepository tenantRepository;
    private final Validator validator;
    private final InstallerTenantSlug installerTenantSlug;
    private final InstallerNamePolicy installerNamePolicy;

    public String requireAllowed() {
        String tenantId = tenantIdProvider.getTenantId();
        String name = tenantRepository.findById(tenantId)
                .map(Tenant::getName)
                .map(String::trim)
                .filter(this::passesSignupRule)
                .orElseThrow(InstallerNotAvailableException::new);
        requireNoBrand(tenantId, name);
        return name;
    }

    private void requireNoBrand(String tenantId, String name) {
        String slug = installerTenantSlug.slug();
        InstallerNameVerdict verdict = installerNamePolicy.verdict(tenantId, name, slug);
        if (!verdict.isAllowed()) {
            log.warn("Installer not issued for tenant {}: the company name check refused it, {}", tenantId, verdict);
            throw new InstallerNotAvailableException();
        }
    }

    private boolean passesSignupRule(String name) {
        SignupName signupName = new SignupName(name);
        return validator.validate(signupName).isEmpty();
    }

    @AllArgsConstructor
    private static class SignupName {

        @TenantName
        private final String name;
    }
}
