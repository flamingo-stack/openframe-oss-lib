package com.openframe.authz.service.tenant;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.authz.dto.TenantRegistrationRequest;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.service.processor.RegistrationProcessor;
import com.openframe.authz.service.user.UserService;
import com.openframe.authz.web.ClientIp;
import com.openframe.core.email.EmailDomainPolicy;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

import static com.openframe.data.document.audit.AuditAction.TENANT_REGISTER;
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
    private final AuditedMethodRunner auditedMethodRunner;
    private final AuthAudit authAudit;

    public Tenant registerTenant(TenantRegistrationRequest request) {
        AuditCall auditCall = AuditCall.of(TENANT_REGISTER, request.reservedTenantId())
                .withDetailsFromResult(registered -> registered == null
                        ? AuthAudit.signupDetails(request.getTenantDomain())
                        : AuthAudit.signupDetails(((Registered) registered).tenant()))
                .withCompare(false)
                .withTargetIdInResult(true)
                .withTargetIdFromResult(registered -> ((Registered) registered).tenant().getId())
                .withTargetNameOf(_ -> request.getTenantName())
                .withRepeatedRefusalKey(ClientIp.current())
                .withTenantIdOf(registered -> registered == null ? null : ((Registered) registered).tenant().getId())
                .withActorOf(registered -> registered == null
                        ? authAudit.unprovenActor(request.getEmail())
                        : authAudit.actorOf(((Registered) registered).owner()));
        return auditedMethodRunner.run(auditCall, () -> register(request)).tenant();
    }

    private record Registered(Tenant tenant, AuthUser owner) {
    }

    private Registered register(TenantRegistrationRequest request) {

        registrationProcessor.preProcessTenantRegistration(request);

        String tenantDomain = request.getTenantDomain().toLowerCase(ROOT);
        String userEmail = request.getEmail().toLowerCase(ROOT);

        emailDomainPolicy.ensureEmailAllowed(userEmail);

        if (tenantService.existByDomain(tenantDomain)) {
            throw new IllegalArgumentException("This domain is already in use. Please try a different one.");
        }

        boolean hasActiveUser = userService.existsActiveByEmail(userEmail);

        if (hasActiveUser) {
            throw new IllegalArgumentException("This account already belongs to another tenant.");
        }

        String reservedTenantId = registrationProcessor.reserveTenantIdForRegistration(request);
        Tenant tenant = tenantService.createTenant(reservedTenantId, request.getTenantName(), tenantDomain);

        // Verified-at-creation when the SSO flow proved the email, so downstream post-processing
        // (e.g. the SaaS verification email) sees the final state rather than racing an update.
        AuthUser user = request.isEmailPreVerified()
                ? userService.registerVerifiedUser(tenant.getId(), userEmail, request.getFirstName(),
                        request.getLastName(), request.getPassword(), List.of(OWNER), AuthAudit.SIGNUP)
                : userService.registerUser(tenant.getId(), userEmail, request.getFirstName(),
                        request.getLastName(), request.getPassword(), List.of(OWNER), AuthAudit.SIGNUP);

        tenant.setOwnerId(user.getId());

        Tenant savedTenant = tenantService.save(tenant);

        organizationService.createDefaultOrganization(savedTenant.getId());

        registrationProcessor.postProcessTenantRegistration(savedTenant, user, request);

        return new Registered(savedTenant, user);
    }
}
