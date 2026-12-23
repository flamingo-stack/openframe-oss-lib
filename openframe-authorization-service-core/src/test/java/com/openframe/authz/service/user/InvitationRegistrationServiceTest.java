package com.openframe.authz.service.user;

import com.openframe.authz.dto.InvitationRegistrationRequest;
import com.openframe.authz.exception.OwnerCannotSwitchTenantException;
import com.openframe.authz.exception.UserActiveInAnotherTenantException;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.service.processor.RegistrationProcessor;
import com.openframe.authz.service.processor.UserDeactivationProcessor;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.authz.service.sso.SsoIdentityService;
import com.openframe.authz.service.validation.InvitationValidator;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.auth.AuthInvitation;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.user.InvitationStatus;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.repository.auth.AuthInvitationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static com.openframe.authz.support.SsoTestFixtures.activeUser;
import static com.openframe.core.exception.AuthErrorCode.INVITATION_USED;
import static com.openframe.core.exception.AuthErrorCode.PASSWORD_LOGIN_DISABLED;
import static com.openframe.data.document.audit.AuditAction.INVITATION_ACCEPT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvitationRegistrationServiceTest {

    @Mock
    private UserService userService;
    @Mock
    private AuthInvitationRepository invitationRepository;
    @Mock
    private RegistrationProcessor registrationProcessor;
    @Mock
    private UserDeactivationProcessor userDeactivationProcessor;
    @Mock
    private InvitationValidator invitationValidator;
    @Mock
    private SsoIdentityService ssoIdentityService;
    @Mock
    private SSOConfigService ssoConfigService;
    @Mock
    private AuthAudit authAudit;
    @Captor
    private ArgumentCaptor<Supplier<AuthUser>> work;
    @InjectMocks
    private InvitationRegistrationService service;

    private AuthInvitation invitation;

    @BeforeEach
    void setUp() {
        invitation = AuthInvitation.builder().id("inv-1").tenantId("target").email("invitee@acme.com")
                .roles(List.of(UserRole.ADMIN)).status(InvitationStatus.PENDING).build();
        lenient().when(invitationValidator.load("inv-1")).thenReturn(invitation);
    }

    private static InvitationRegistrationRequest request(Boolean switchTenant) {
        return InvitationRegistrationRequest.builder().invitationId("inv-1").firstName("In").lastName("Vitee")
                .password("Str0ng-password!").switchTenant(switchTenant).build();
    }

    @Test
    void shouldCreateVerifiedUserWithInvitationEmailAndRoles() {
        auditRunsTheAccept();
        AuthUser created = activeUser("new", "target", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.empty());
        when(userService.registerMemberFromInvitation("target", "invitee@acme.com", "In", "Vitee", "Str0ng-password!",
                MemberAccess.legacy(List.of(UserRole.ADMIN)))).thenReturn(created);

        assertThat(service.registerByInvitation(request(null))).isSameAs(created);
        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
        verify(invitationRepository).save(invitation);
        verify(registrationProcessor).postProcessInvitationRegistration(any(), any(), any());
    }

    @Test
    void shouldReuseExistingMemberOfTheSameTenant() {
        auditRunsTheAccept();
        AuthUser member = activeUser("member", "target", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(member));

        assertThat(service.registerByInvitation(request(null))).isSameAs(member);
        verify(userService).markEmailVerified("member", "invitation");
        verify(userService, never()).registerMemberFromInvitation(any(), any(), any(), any(), any(), any(MemberAccess.class));
    }

    @Test
    void shouldRejectUserActiveInAnotherTenantWithoutSwitch() {
        auditRunsTheAccept();
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(activeUser("u", "old", "invitee@acme.com")));

        assertThatThrownBy(() -> service.registerByInvitation(request(false)))
                .isInstanceOf(UserActiveInAnotherTenantException.class);
        verify(userService, never()).deactivateUser(any());
        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.PENDING);
    }

    @Test
    void shouldNeverLetOwnerSwitchTenant() {
        auditRunsTheAccept();
        AuthUser owner = activeUser("u", "old", "invitee@acme.com");
        owner.setRoles(List.of(UserRole.OWNER));
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(owner));

        assertThatThrownBy(() -> service.registerByInvitation(request(true)))
                .isInstanceOf(OwnerCannotSwitchTenantException.class);
        verify(userService, never()).deactivateUser(any());
        verify(ssoIdentityService, never()).removeUserLinks(anyString());
    }

    @Test
    void shouldDeactivateOldMembershipAndDropLinksBeforeCreatingNewUser() {
        auditRunsTheAccept();
        AuthUser old = activeUser("old-user", "old", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(old));
        when(userService.registerMemberFromInvitation(any(), any(), any(), any(), any(), any(MemberAccess.class)))
                .thenReturn(activeUser("new-user", "target", "invitee@acme.com"));

        service.registerByInvitation(request(true));

        InOrder order = inOrder(userService, ssoIdentityService, userDeactivationProcessor);
        order.verify(userService).deactivateUser(old);
        order.verify(ssoIdentityService).removeUserLinks("old-user");
        order.verify(userDeactivationProcessor).postProcessDeactivation(old);
        order.verify(userService).registerMemberFromInvitation(any(), any(), any(), any(), any(), any(MemberAccess.class));
    }

    @Test
    void shouldAbortSwitchWhenLinkRemovalFails() {
        auditRunsTheAccept();
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(activeUser("old-user", "old", "invitee@acme.com")));
        doThrow(new IllegalStateException("mongo")).when(ssoIdentityService).removeUserLinks("old-user");

        assertThatThrownBy(() -> service.registerByInvitation(request(true))).isInstanceOf(IllegalStateException.class);
        verify(userService, never()).registerMemberFromInvitation(any(), any(), any(), any(), any(), any(MemberAccess.class));
        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.PENDING);
    }

    @Test
    void shouldTreatOnlyUnknownEmailInTargetTenantAsNewMember() {
        when(userService.findActiveByEmailAndTenant("invitee@acme.com", "target")).thenReturn(Optional.empty());
        assertThat(service.isNewMemberJoin("inv-1", null)).isTrue();

        when(userService.findActiveByEmailAndTenant("invitee@acme.com", "target"))
                .thenReturn(Optional.of(activeUser("m", "target", "invitee@acme.com")));
        assertThat(service.isNewMemberJoin("inv-1", null)).isFalse();
    }

    @Test
    void shouldRefusePasswordAcceptanceWhenOpenframeLoginIsOff() {
        auditRunsTheAccept();
        doThrow(new AuthFlowException(PASSWORD_LOGIN_DISABLED, PASSWORD_LOGIN_DISABLED.getMessage()))
                .when(ssoConfigService).refuseUnlessOpenframeLoginEnabled("target");

        assertThatThrownBy(() -> service.registerByInvitationWithPassword(request(null)))
                .isInstanceOf(AuthFlowException.class);
        verify(userService, never()).registerMemberFromInvitation(any(), any(), any(), any(), any(), any(MemberAccess.class));
        verify(invitationRepository, never()).save(any());
    }

    @Test
    void shouldAcceptWithPasswordWhenOpenframeLoginIsOn() {
        auditRunsTheAccept();
        AuthUser member = activeUser("u1", "target", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(member));

        assertThat(service.registerByInvitationWithPassword(request(null))).isSameAs(member);
        verify(ssoConfigService).refuseUnlessOpenframeLoginEnabled("target");
    }

    @Test
    void shouldNotApplyTheSwitchToSsoAcceptance() {
        auditRunsTheAccept();
        AuthUser member = activeUser("u1", "target", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(member));

        service.registerByInvitation(request(null));

        verify(ssoConfigService, never()).refuseUnlessOpenframeLoginEnabled(any());
    }

    @Test
    void registerByInvitationWithPassword_unknownInvitation_recordsNotFoundRefusalWithNoEmail() {
        when(invitationValidator.load("missing")).thenThrow(new NotFoundException("Invitation not found"));
        InvitationRegistrationRequest unknown = InvitationRegistrationRequest.builder().invitationId("missing").build();

        assertThatThrownBy(() -> service.registerByInvitationWithPassword(unknown))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Invitation not found");
        verify(authAudit).recordRefused(INVITATION_ACCEPT, null, "INVITATION_NOT_FOUND");
    }

    @Test
    void registerByInvitationWithPassword_passwordLoginOff_refusalIsPartOfTheAuditedAccept() {
        doThrow(new AuthFlowException(PASSWORD_LOGIN_DISABLED, "Password login is disabled"))
                .when(ssoConfigService).refuseUnlessOpenframeLoginEnabled("target");

        service.registerByInvitationWithPassword(request(null));

        assertThatThrownBy(() -> acceptedWork().get())
                .isInstanceOf(AuthFlowException.class)
                .hasMessage("Password login is disabled");
    }

    @Test
    void registerByInvitation_refusedUnderAnotherIdentity_refusalNamesTheProviderEmail() {
        InvitationRegistrationRequest sso = InvitationRegistrationRequest.fromSso("inv-1", "In", "Vitee", null, false,
                "b@other.com");

        service.registerByInvitation(sso);

        verify(authAudit).acceptInvitation(eq(invitation), eq("b@other.com"), eq(false), any());
    }

    @Test
    void isNewMemberJoin_invitationUsed_refusalNamesTheProviderEmail() {
        service.isNewMemberJoin("inv-1", "b@other.com");

        verify(authAudit).checkInvitation(eq(invitation), eq("b@other.com"), any());
    }

    @Test
    void registerByInvitation_invitationNotAcceptable_refusesAndAddsNoUser() {
        // setup
        auditRunsTheAccept();
        invitationIsUsed();

        // execution
        assertThatThrownBy(() -> service.registerByInvitation(request(null)))
                .isInstanceOf(AuthFlowException.class)
                .hasMessage("Invitation already used or revoked");

        // verifications
        verify(userService, never()).registerUserFromInvitation(any(), any(), any(), any(), any(), any());
        verify(invitationRepository, never()).save(any());
    }

    @Test
    void registerByInvitationWithPassword_invitationNotAcceptable_refusesAndAddsNoUser() {
        // setup
        auditRunsTheAccept();
        invitationIsUsed();

        // execution
        assertThatThrownBy(() -> service.registerByInvitationWithPassword(request(null)))
                .isInstanceOf(AuthFlowException.class)
                .hasMessage("Invitation already used or revoked");

        // verifications
        verify(userService, never()).registerUserFromInvitation(any(), any(), any(), any(), any(), any());
        verify(invitationRepository, never()).save(any());
    }

    @Test
    void requireAcceptable_invitationNotAcceptable_refuses() {
        // setup
        doAnswer(call -> {
            call.<Runnable>getArgument(2).run();
            return null;
        }).when(authAudit).checkInvitation(eq(invitation), isNull(), any());
        invitationIsUsed();

        // execution
        Throwable refusal = catchThrowable(() -> service.requireAcceptable("inv-1"));

        // verifications
        assertThat(refusal)
                .isInstanceOf(AuthFlowException.class)
                .hasMessage("Invitation already used or revoked");
    }

    private void invitationIsUsed() {
        doThrow(new AuthFlowException(INVITATION_USED, "Invitation already used or revoked"))
                .when(invitationValidator).ensureAcceptable(invitation);
    }

    private void auditRunsTheAccept() {
        when(authAudit.acceptInvitation(eq(invitation), isNull(), eq(false), any()))
                .thenAnswer(call -> call.<Supplier<AuthUser>>getArgument(3).get());
    }

    private Supplier<AuthUser> acceptedWork() {
        verify(authAudit).acceptInvitation(eq(invitation), isNull(), eq(false), work.capture());
        return work.getValue();
    }
}
