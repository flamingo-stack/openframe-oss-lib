package com.openframe.authz.service.user;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.authz.dto.InvitationRegistrationRequest;
import com.openframe.authz.exception.OwnerCannotSwitchTenantException;
import com.openframe.authz.exception.UserActiveInAnotherTenantException;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.security.SsoAcceptor;
import com.openframe.authz.service.processor.RegistrationProcessor;
import com.openframe.authz.service.processor.UserDeactivationProcessor;
import com.openframe.authz.service.sso.SSOConfigService;
import com.openframe.authz.service.sso.SsoIdentityService;
import com.openframe.authz.service.validation.InvitationValidator;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.data.document.auth.AuthInvitation;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.user.InvitationStatus;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.repository.auth.AuthInvitationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;
import java.util.Optional;

import static com.openframe.authz.support.ServletTestSupport.bind;
import static com.openframe.authz.support.ServletTestSupport.unbind;
import static com.openframe.authz.support.SsoTestFixtures.activeUser;
import static com.openframe.core.exception.AuthErrorCode.ACCOUNT_CONTROL_NOT_PROVEN;
import static com.openframe.core.exception.AuthErrorCode.INVITATION_USED;
import static com.openframe.core.exception.AuthErrorCode.PASSWORD_LOGIN_DISABLED;
import static com.openframe.data.document.audit.AuditAction.INVITATION_ACCEPT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
    @Mock(answer = Answers.CALLS_REAL_METHODS)
    private AuditedMethodRunner auditedMethodRunner;
    @Mock
    private AuthAudit authAudit;
    @InjectMocks
    private InvitationRegistrationService service;

    private AuthInvitation invitation;

    @BeforeEach
    void setUp() {
        invitation = AuthInvitation.builder().id("inv-1").tenantId("target").email("invitee@acme.com")
                .roles(List.of(UserRole.ADMIN)).status(InvitationStatus.PENDING).build();
        lenient().when(invitationValidator.load("inv-1")).thenReturn(invitation);
    }

    @AfterEach
    void tearDown() {
        unbind();
    }

    private static final SsoAcceptor INVITEE_BY_TRUSTED_EMAIL = new SsoAcceptor("invitee@acme.com", true, null);

    /** An SSO acceptance by someone the provider vouches for as the invited email */
    private static InvitationRegistrationRequest request(Boolean switchTenant) {
        return acceptedBy(switchTenant, INVITEE_BY_TRUSTED_EMAIL);
    }

    private static InvitationRegistrationRequest acceptedBy(Boolean switchTenant, SsoAcceptor acceptor) {
        return InvitationRegistrationRequest.builder().invitationId("inv-1").firstName("In").lastName("Vitee")
                .password("Str0ng-password!").switchTenant(switchTenant).ssoAcceptor(acceptor).build();
    }

    private AuthUser accountInAnotherTenant() {
        AuthUser account = activeUser("old-user", "old", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(account));
        return account;
    }

    private void assertSwitchRefused(InvitationRegistrationRequest request) {
        assertThatThrownBy(() -> service.registerByInvitation(request))
                .isInstanceOfSatisfying(AuthFlowException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ACCOUNT_CONTROL_NOT_PROVEN));
        verify(userService, never()).deactivateUser(any());
        verify(ssoIdentityService, never()).removeUserLinks(anyString());
        verify(userService, never()).registerUserFromInvitation(any(), any(), any(), any(), any(), any());
        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.PENDING);
    }

    @Test
    void registerByInvitation_switchByAnotherProviderEmail_refusedAndAccountUntouched() {
        accountInAnotherTenant();

        assertSwitchRefused(acceptedBy(true, new SsoAcceptor("inviter@target.com", true, null)));
    }

    @Test
    void registerByInvitation_switchByUntrustedInvitedEmail_refused() {
        accountInAnotherTenant();

        assertSwitchRefused(acceptedBy(true, new SsoAcceptor("invitee@acme.com", false, null)));
    }

    @Test
    void registerByInvitation_switchWithNoSsoEvidence_refused() {
        accountInAnotherTenant();

        assertSwitchRefused(acceptedBy(true, null));
    }

    @Test
    void registerByInvitation_switchByIdentityLinkedToAnotherUser_refused() {
        accountInAnotherTenant();

        assertSwitchRefused(acceptedBy(true, new SsoAcceptor("relay@privaterelay.appleid.com", true, "someone-else")));
    }

    @Test
    void registerByInvitation_switchByIdentityLinkedToTheAccount_movesItDespiteAnotherEmail() {
        AuthUser account = accountInAnotherTenant();
        when(userService.registerUserFromInvitation(any(), any(), any(), any(), any(), any()))
                .thenReturn(activeUser("new-user", "target", "invitee@acme.com"));

        service.registerByInvitation(acceptedBy(true, new SsoAcceptor("relay@privaterelay.appleid.com", false, "old-user")));

        verify(userService).deactivateUser(account);
    }

    @Test
    void registerByInvitation_trustedEmailInAnotherCase_countsAsTheAccountEmail() {
        AuthUser account = accountInAnotherTenant();
        when(userService.registerUserFromInvitation(any(), any(), any(), any(), any(), any()))
                .thenReturn(activeUser("new-user", "target", "invitee@acme.com"));

        service.registerByInvitation(acceptedBy(true, new SsoAcceptor("Invitee@ACME.com", true, null)));

        verify(userService).deactivateUser(account);
    }

    @Test
    void registerByInvitation_memberOfTheTenantByAnotherIdentity_isNotSignedInAsThatMember() {
        when(userService.findActiveByEmail("invitee@acme.com"))
                .thenReturn(Optional.of(activeUser("member", "target", "invitee@acme.com")));

        assertSwitchRefused(acceptedBy(null, new SsoAcceptor("inviter@target.com", true, null)));
        verify(userService, never()).markEmailVerified(any(), any());
    }

    @Test
    void registerByInvitation_newInvitee_needsNoProofOfAnAccount() {
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.empty());
        AuthUser created = activeUser("new", "target", "invitee@acme.com");
        when(userService.registerUserFromInvitation(any(), any(), any(), any(), any(), any())).thenReturn(created);

        assertThat(service.registerByInvitation(acceptedBy(null, new SsoAcceptor("relay@privaterelay.appleid.com", false, null))))
                .isSameAs(created);
    }

    @Test
    void registerByInvitationWithPassword_switchWithAnotherPassword_refusedAndAccountUntouched() {
        AuthUser account = accountInAnotherTenant();
        when(userService.passwordMatches(account, "Str0ng-password!")).thenReturn(false);

        assertThatThrownBy(() -> service.registerByInvitationWithPassword(acceptedBy(true, null)))
                .isInstanceOfSatisfying(AuthFlowException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ACCOUNT_CONTROL_NOT_PROVEN));
        verify(userService, never()).deactivateUser(any());
        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.PENDING);
    }

    @Test
    void registerByInvitationWithPassword_switchWithTheAccountPassword_movesTheAccount() {
        AuthUser account = accountInAnotherTenant();
        when(userService.passwordMatches(account, "Str0ng-password!")).thenReturn(true);
        when(userService.registerUserFromInvitation(any(), any(), any(), any(), any(), any()))
                .thenReturn(activeUser("new-user", "target", "invitee@acme.com"));

        service.registerByInvitationWithPassword(acceptedBy(true, null));

        verify(userService).deactivateUser(account);
    }

    @Test
    void registerByInvitationWithPassword_ssoEvidenceInTheRequest_doesNotReplaceThePassword() {
        AuthUser account = accountInAnotherTenant();
        when(userService.passwordMatches(account, "Str0ng-password!")).thenReturn(false);

        assertThatThrownBy(() -> service.registerByInvitationWithPassword(acceptedBy(true, INVITEE_BY_TRUSTED_EMAIL)))
                .isInstanceOf(AuthFlowException.class);
        verify(userService, never()).deactivateUser(any());
    }

    @Test
    void isNewMemberJoin_accountExistsAndAcceptorDoesNotControlIt_refusedBeforeTheConsentPage() {
        accountInAnotherTenant();

        assertThatThrownBy(() -> service.isNewMemberJoin("inv-1", new SsoAcceptor("inviter@target.com", true, null)))
                .isInstanceOfSatisfying(AuthFlowException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ACCOUNT_CONTROL_NOT_PROVEN));
    }

    @Test
    void isNewMemberJoin_accountExistsAndAcceptorControlsIt_isANewMemberOfTheTargetTenant() {
        accountInAnotherTenant();
        when(userService.findActiveByEmailAndTenant("invitee@acme.com", "target")).thenReturn(Optional.empty());

        assertThat(service.isNewMemberJoin("inv-1", INVITEE_BY_TRUSTED_EMAIL)).isTrue();
    }

    @Test
    void shouldCreateVerifiedUserWithInvitationEmailAndRoles() {
        AuthUser created = activeUser("new", "target", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.empty());
        when(userService.registerUserFromInvitation("target", "invitee@acme.com", "In", "Vitee", "Str0ng-password!",
                List.of(UserRole.ADMIN))).thenReturn(created);

        assertThat(service.registerByInvitation(request(null))).isSameAs(created);
        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
        verify(invitationRepository).save(invitation);
        verify(registrationProcessor).postProcessInvitationRegistration(any(), any(), any());
    }

    @Test
    void shouldReuseExistingMemberOfTheSameTenant() {
        AuthUser member = activeUser("member", "target", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(member));

        assertThat(service.registerByInvitation(request(null))).isSameAs(member);
        verify(userService).markEmailVerified("member", "invitation");
        verify(userService, never()).registerUserFromInvitation(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldRejectUserActiveInAnotherTenantWithoutSwitch() {
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(activeUser("u", "old", "invitee@acme.com")));

        assertThatThrownBy(() -> service.registerByInvitation(request(false)))
                .isInstanceOf(UserActiveInAnotherTenantException.class);
        verify(userService, never()).deactivateUser(any());
        assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.PENDING);
    }

    @Test
    void shouldNeverLetOwnerSwitchTenant() {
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
        AuthUser old = activeUser("old-user", "old", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(old));
        when(userService.registerUserFromInvitation(any(), any(), any(), any(), any(), any()))
                .thenReturn(activeUser("new-user", "target", "invitee@acme.com"));

        service.registerByInvitation(request(true));

        InOrder order = inOrder(userService, ssoIdentityService, userDeactivationProcessor);
        order.verify(userService).deactivateUser(old);
        order.verify(ssoIdentityService).removeUserLinks("old-user");
        order.verify(userDeactivationProcessor).postProcessDeactivation(old);
        order.verify(userService).registerUserFromInvitation(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldAbortSwitchWhenLinkRemovalFails() {
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(activeUser("old-user", "old", "invitee@acme.com")));
        doThrow(new IllegalStateException("mongo")).when(ssoIdentityService).removeUserLinks("old-user");

        assertThatThrownBy(() -> service.registerByInvitation(request(true))).isInstanceOf(IllegalStateException.class);
        verify(userService, never()).registerUserFromInvitation(any(), any(), any(), any(), any(), any());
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
        doThrow(new AuthFlowException(PASSWORD_LOGIN_DISABLED, PASSWORD_LOGIN_DISABLED.getMessage()))
                .when(ssoConfigService).refuseUnlessOpenframeLoginEnabled("target");

        assertThatThrownBy(() -> service.registerByInvitationWithPassword(request(null)))
                .isInstanceOf(AuthFlowException.class);
        verify(userService, never()).registerUserFromInvitation(any(), any(), any(), any(), any(), any());
        verify(invitationRepository, never()).save(any());
    }

    @Test
    void shouldAcceptWithPasswordWhenOpenframeLoginIsOn() {
        AuthUser member = activeUser("u1", "target", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(member));

        when(userService.passwordMatches(member, "Str0ng-password!")).thenReturn(true);

        assertThat(service.registerByInvitationWithPassword(request(null))).isSameAs(member);
        verify(ssoConfigService).refuseUnlessOpenframeLoginEnabled("target");
    }

    @Test
    void shouldNotApplyTheSwitchToSsoAcceptance() {
        AuthUser member = activeUser("u1", "target", "invitee@acme.com");
        when(userService.findActiveByEmail("invitee@acme.com")).thenReturn(Optional.of(member));

        service.registerByInvitation(request(null));

        verify(ssoConfigService, never()).refuseUnlessOpenframeLoginEnabled(any());
    }

    @Test
    void registerByInvitationWithPassword_unknownInvitation_recordsNotFoundRefusalWithNoEmail() {
        when(invitationValidator.load("missing")).thenThrow(new IllegalArgumentException("Invitation not found"));
        InvitationRegistrationRequest unknown = InvitationRegistrationRequest.builder().invitationId("missing").build();

        assertThatThrownBy(() -> service.registerByInvitationWithPassword(unknown))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invitation not found");
        verify(authAudit).recordRefused(INVITATION_ACCEPT, null, "INVITATION_NOT_FOUND");
    }

    @Test
    void registerByInvitationWithPassword_passwordLoginOff_refusalIsPartOfTheAuditedAccept() {
        doThrow(new AuthFlowException(PASSWORD_LOGIN_DISABLED, "Password login is disabled"))
                .when(ssoConfigService).refuseUnlessOpenframeLoginEnabled("target");

        assertThatThrownBy(() -> service.registerByInvitationWithPassword(request(null)))
                .isInstanceOf(AuthFlowException.class)
                .hasMessage("Password login is disabled");
        assertThat(auditedCall().action()).isEqualTo(INVITATION_ACCEPT);
    }

    @Test
    void registerByInvitation_refusedUnderAnotherIdentity_actorIsTheInvitedEmailWithNoId() {
        AuditActor invited = AuditActor.fromUser(null, "invitee@acme.com", List.of(), null, "platform");
        when(authAudit.unprovenActor("invitee@acme.com")).thenReturn(invited);

        assertThat(refusedSsoAccept().actorOf().apply(null)).isSameAs(invited);
    }

    @Test
    void registerByInvitation_refusedUnderAnotherIdentity_refusalNamesTheProviderEmail() {
        assertThat(refusedSsoAccept().detailsFromResult().apply(null)).containsEntry("providerEmail", "b@other.com");
    }

    @Test
    void registerByInvitation_refused_refusalIsStoredInTheInvitingTenant() {
        assertThat(refusedSsoAccept().tenantIdOf().apply(null)).isEqualTo("target");
    }

    @Test
    void registerByInvitation_refused_refusalIsCountedPerClientAddressAndInvitation() {
        MockHttpServletRequest client = new MockHttpServletRequest();
        client.setRemoteAddr("203.0.113.7");
        bind(client);

        assertThat(refusedSsoAccept().repeatedRefusalKey()).isEqualTo("203.0.113.7:inv-1");
    }

    @Test
    void isNewMemberJoin_invitationUsed_refusalNamesTheProviderEmail() {
        invitationAlreadyUsed();

        assertThatThrownBy(() -> service.isNewMemberJoin("inv-1", new SsoAcceptor("b@other.com", true, null)))
                .isInstanceOf(AuthFlowException.class)
                .hasMessage("Invitation already used or revoked");
        assertThat(auditedCall().detailsFromResult().apply(null)).containsEntry("providerEmail", "b@other.com");
    }

    private AuditCall refusedSsoAccept() {
        invitationAlreadyUsed();
        InvitationRegistrationRequest sso = InvitationRegistrationRequest.fromSso("inv-1", "In", "Vitee", null, false,
                "b@other.com");

        assertThatThrownBy(() -> service.registerByInvitation(sso))
                .isInstanceOf(AuthFlowException.class)
                .hasMessage("Invitation already used or revoked");
        return auditedCall();
    }

    private AuditCall auditedCall() {
        ArgumentCaptor<AuditCall> call = ArgumentCaptor.forClass(AuditCall.class);
        verify(auditedMethodRunner).run(call.capture(), any());
        return call.getValue();
    }

    private void invitationAlreadyUsed() {
        doThrow(new AuthFlowException(INVITATION_USED, "Invitation already used or revoked"))
                .when(invitationValidator).ensureAcceptable(invitation);
    }
}
