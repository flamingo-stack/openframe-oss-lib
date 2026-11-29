package com.openframe.authz.service.user;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.authz.dto.InvitationRegistrationRequest;
import com.openframe.authz.exception.OwnerCannotSwitchTenantException;
import com.openframe.authz.exception.UserActiveInAnotherTenantException;
import com.openframe.authz.security.AuthAudit;
import com.openframe.data.document.user.UserRole;
import com.openframe.authz.service.processor.RegistrationProcessor;
import com.openframe.authz.service.processor.UserDeactivationProcessor;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.authz.service.sso.SsoIdentityService;
import com.openframe.authz.service.validation.InvitationValidator;
import com.openframe.authz.web.ClientIp;
import com.openframe.data.document.auth.AuthInvitation;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.repository.auth.AuthInvitationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.openframe.data.document.audit.AuditAction.INVITATION_ACCEPT;
import static com.openframe.data.document.user.InvitationStatus.ACCEPTED;
import static java.lang.Boolean.TRUE;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvitationRegistrationService {

    private static final String AGREE_TERMS = "agreeTerms";

    private final UserService userService;
    private final AuthInvitationRepository invitationRepository;
    private final RegistrationProcessor registrationProcessor;
    private final UserDeactivationProcessor userDeactivationProcessor;
    private final InvitationValidator invitationValidator;
    private final SsoIdentityService ssoIdentityService;
    private final SSOConfigService ssoConfigService;
    private final AuditedMethodRunner auditedMethodRunner;
    private final AuthAudit authAudit;

    /**
     * Whether accepting this invitation would CREATE a user in the target tenant (vs an existing
     * active member simply re-accepting). Drives the one-last-step consent gate.
     */
    public boolean isNewMemberJoin(String invitationId, String providerEmail) {
        AuthInvitation invitation = requireAcceptable(invitationId, providerEmail);
        return userService.findActiveByEmailAndTenant(invitation.getEmail(), invitation.getTenantId()).isEmpty();
    }

    public AuthInvitation requireAcceptable(String invitationId) {
        return requireAcceptable(invitationId, null);
    }

    private AuthInvitation requireAcceptable(String invitationId, String providerEmail) {
        AuthInvitation invitation = load(invitationId);
        AuditCall refusalOnly = acceptAuditCall(invitation, providerEmail, false)
                .withCompare(false)
                .withStoreIf(_ -> false);
        auditedMethodRunner.run(refusalOnly, () -> {
            invitationValidator.ensureAcceptable(invitation);
            return null;
        });
        return invitation;
    }

    /**
     * Acceptance with a password chosen by the invitee. The SSO flows call
     * {@link #registerByInvitation} directly, so they work while OpenFrame login is off.
     */
    public AuthUser registerByInvitationWithPassword(InvitationRegistrationRequest request) {
        AuthInvitation invitation = load(request.getInvitationId());
        return auditedMethodRunner.run(acceptAuditCall(invitation, null, false), () -> {
            invitationValidator.ensureAcceptable(invitation);
            ssoConfigService.refuseUnlessOpenframeLoginEnabled(invitation.getTenantId());
            return accept(invitation, request);
        });
    }

    public AuthUser registerByInvitation(InvitationRegistrationRequest request) {
        AuthInvitation invitation = load(request.getInvitationId());
        AuditCall auditCall = acceptAuditCall(invitation, request.getProviderEmail(), request.isAgreeTerms());
        return auditedMethodRunner.run(auditCall, () -> {
            invitationValidator.ensureAcceptable(invitation);
            return accept(invitation, request);
        });
    }

    private AuthInvitation load(String invitationId) {
        try {
            return invitationValidator.load(invitationId);
        } catch (IllegalArgumentException e) {
            authAudit.recordRefused(INVITATION_ACCEPT, null, AuthAudit.INVITATION_NOT_FOUND);
            throw e;
        }
    }

    private AuditCall acceptAuditCall(AuthInvitation invitation, String providerEmail, boolean agreeTerms) {
        Map<String, Object> details = new LinkedHashMap<>(AuthAudit.providerEmailDetails(providerEmail, invitation.getEmail()));
        if (agreeTerms) {
            details.put(AGREE_TERMS, true);
        }
        return AuditCall.of(INVITATION_ACCEPT, invitation.getId(), details)
                .withTenantIdOf(_ -> invitation.getTenantId())
                .withRepeatedRefusalKey(ClientIp.current() + ":" + invitation.getId())
                .withActorOf(joined -> joined == null
                        ? authAudit.unprovenActor(invitation.getEmail())
                        : authAudit.actorOf((AuthUser) joined));
    }

    private AuthUser accept(AuthInvitation invitation, InvitationRegistrationRequest request) {
        String targetTenantId = invitation.getTenantId();

        var existing = userService.findActiveByEmail(invitation.getEmail());
        if (existing.isPresent()) {
            AuthUser reuse = handleExistingActiveUser(existing.get(), targetTenantId, invitation, request);
            if (reuse != null) {
                markVerifiedQuietly(reuse);
                acceptInvitation(invitation, reuse, request);
                return reuse;
            }
        }

        AuthUser user = createUserForInvitation(targetTenantId, invitation, request);
        acceptInvitation(invitation, user, request);
        return user;
    }

    /**
     * If user already belongs to target tenant: accept invitation and return existing user.
     * If user belongs to another tenant:
     *   - when switchTenant=true: deactivate and continue (return null to proceed with creation)
     *   - otherwise: throw
     */
    private AuthUser handleExistingActiveUser(AuthUser user,
                                              String targetTenantId,
                                              AuthInvitation invitation,
                                              InvitationRegistrationRequest request) {
        if (targetTenantId.equals(user.getTenantId())) {
            return user;
        }
        if (TRUE.equals(request.getSwitchTenant())) {
            if (user.getRoles().contains(UserRole.OWNER)) {
                throw new OwnerCannotSwitchTenantException(invitation.getEmail());
            }
            userService.deactivateUser(user);
            // Tenant switch is an explicit lifecycle action — the one context where touching links
            // is allowed. Drop the departing (now-deactivated) user's links so the identity binds
            // cleanly to the new tenant's account on first login instead of dead-ending on a
            // deactivated user and logging a conflict every time. Intentionally NOT best-effort
            // (unlike account-deletion's link cleanup): a failure here must abort the switch rather
            // than leave a stale link that would silently route the invitee back to the old tenant.
            ssoIdentityService.removeUserLinks(user.getId());
            userDeactivationProcessor.postProcessDeactivation(user);
            authAudit.recordTenantMove(user);
            return null;
        }
        throw new UserActiveInAnotherTenantException(invitation.getEmail());
    }

    private AuthUser createUserForInvitation(String targetTenantId,
                                             AuthInvitation invitation,
                                             InvitationRegistrationRequest request) {
        return userService.registerUserFromInvitation(
                targetTenantId,
                invitation.getEmail(),
                request.getFirstName(),
                request.getLastName(),
                request.getPassword(),
                invitation.getRoles()
        );
    }

    private void acceptInvitation(AuthInvitation invitation, AuthUser user, InvitationRegistrationRequest request) {
        invitation.setStatus(ACCEPTED);
        invitationRepository.save(invitation);
        registrationProcessor.postProcessInvitationRegistration(user, invitation.getId(), request);
    }

    private void markVerifiedQuietly(AuthUser user) {
        try {
            userService.markEmailVerified(user.getId(), AuthAudit.INVITATION);
        } catch (Exception ignored) {
            // Do not block invitation acceptance if verification update fails
        }
    }
}


