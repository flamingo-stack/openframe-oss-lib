package com.openframe.authz.service.tenant;

import com.openframe.authz.dto.TenantRegistrationRequest;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.security.AuthAudit.Registered;
import com.openframe.authz.service.processor.RegistrationProcessor;
import com.openframe.authz.service.user.UserService;
import com.openframe.core.email.EmailDomainPolicy;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

import static com.openframe.data.document.user.UserRole.OWNER;
import static java.util.Locale.ROOT;

@Slf4j
@Service
@RequiredArgsConstructor
public class TenantRegistrationService {

    private final UserService userService;
    private final TenantService tenantService;
    private final RegistrationProcessor registrationProcessor;
    private final EmailDomainPolicy emailDomainPolicy;
    private final OrganizationService organizationService;
    private final AuthAudit authAudit;

    public Tenant registerTenant(TenantRegistrationRequest request) {
        return authAudit.registerTenant(request, () -> register(request));
    }

    private Registered register(TenantRegistrationRequest request) {

        registrationProcessor.preProcessTenantRegistration(request);

        String tenantDomain = request.getTenantDomain().toLowerCase(ROOT);
        String userEmail = request.getEmail().toLowerCase(ROOT);

        emailDomainPolicy.ensureEmailAllowed(userEmail);

        if (tenantService.existByDomain(tenantDomain)) {
            throw new BadRequestException("This domain is already in use. Please try a different one.");
        }

        boolean hasActiveUser = userService.existsActiveByEmail(userEmail);

        if (hasActiveUser) {
            throw new BadRequestException("This account already belongs to another tenant.");
        }

        String reservedTenantId = registrationProcessor.reserveTenantIdForRegistration(request);
        Tenant tenant = tenantService.createTenant(reservedTenantId, request.getTenantName(), tenantDomain);

        // Verified-at-creation when the SSO flow proved the email, so downstream post-processing
        // (e.g. the SaaS verification email) sees the final state rather than racing an update.
        AuthUser user = request.isEmailPreVerified()
                ? userService.registerVerifiedUser(tenant.getId(), userEmail, request.getFirstName(),
                        request.getLastName(), request.getPassword(), List.of(OWNER), AuditVia.SIGNUP.getValue())
                : userService.registerUser(tenant.getId(), userEmail, request.getFirstName(),
                        request.getLastName(), request.getPassword(), List.of(OWNER), AuditVia.SIGNUP.getValue());

        tenant.setOwnerId(user.getId());

        Tenant savedTenant = tenantService.save(tenant);

        organizationService.createDefaultOrganization(savedTenant.getId());

        registrationProcessor.postProcessTenantRegistration(savedTenant, user, request);

        return new Registered(savedTenant, user);
    }
}
