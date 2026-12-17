package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerNotAvailableException;
import com.openframe.core.validation.TenantName;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.repository.tenant.TenantRepository;
import jakarta.validation.Validator;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class InstallerMspName {

    private final TenantIdProvider tenantIdProvider;
    private final TenantRepository tenantRepository;
    private final Validator validator;

    public String requireAllowed() {
        String tenantId = tenantIdProvider.getTenantId();
        return tenantRepository.findById(tenantId)
                .map(Tenant::getName)
                .map(String::trim)
                .filter(this::passesSignupRule)
                .orElseThrow(InstallerNotAvailableException::new);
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
