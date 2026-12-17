package com.openframe.api.service.user;

import com.openframe.data.service.TenantIdProvider;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.AccessChangeEffects;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.api.dto.invitation.InvitationResponse;
import com.openframe.api.dto.shared.MutationError;
import com.openframe.api.mapper.InvitationMapper;
import com.openframe.api.mapper.UserMapper;
import com.openframe.api.service.processor.InvitationProcessor;
import com.openframe.api.service.processor.UserProcessor;
import com.openframe.api.service.user.InvitationService.InviteUsersResult;
import com.openframe.core.email.EmailDomainPolicy;
import com.openframe.core.util.InvitationAcceptToken;
import com.openframe.data.document.user.Invitation;
import com.openframe.data.document.user.InvitationStatus;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.auth.SsoIdentityRepository;
import com.openframe.data.repository.user.InvitationRepository;
import com.openframe.data.repository.tenant.TenantRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.notification.mail.service.EmailService;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.document.audit.AuditOutcome;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static com.openframe.data.document.audit.AuditAction.INVITATION_CREATE;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** inviteUsers: each email on its own, refusals reported at their index, the rest still sent. */
@ExtendWith(MockitoExtension.class)
class InviteUsersTest {

    @Mock private UserRepository userRepository;
    @Mock private SsoIdentityRepository ssoIdentityRepository;
    @Mock private UserProcessor userProcessor;
    @Mock private EmailService emailService;
    @Mock private InvitationRepository invitationRepository;
    @Mock private InvitationProcessor invitationProcessor;
    @Mock private EmailDomainPolicy emailDomainPolicy;
    @Mock private AuditRecorder auditRecorder;

    private InvitationService invitationService() {
        InvitationMapper mapper = new InvitationMapper();
        ReflectionTestUtils.setField(mapper, "ttl", Duration.ofHours(24));
        UserService userService = new UserService(userRepository, ssoIdentityRepository, mock(ApiKeyRepository.class), new UserMapper(),
                userProcessor, emailService, mock(AuditedMethodRunner.class, CALLS_REAL_METHODS), auditRecorder, mock(TenantRepository.class),
                mock(AccessChangeEffects.class));
        return new InvitationService(invitationRepository, mapper, emailService, userService,
                invitationProcessor, emailDomainPolicy, mock(AuditedMethodRunner.class, CALLS_REAL_METHODS),
                auditRecorder, mock(UserAccessService.class), mock(AccessSettingsService.class),
                mock(TenantIdProvider.class));
    }

    @Test
    @DisplayName("a mixed batch: the valid emails are sent in order, every other one is a userError at its index")
    void mixedBatch() {
        when(invitationRepository.save(any(Invitation.class))).thenAnswer(call -> call.getArgument(0));
        when(userRepository.existsByEmailAndStatus(anyString(), eq(UserStatus.ACTIVE)))
                .thenAnswer(call -> "taken@acme.io".equals(call.getArgument(0)));
        doAnswer(call -> {
            if ("x@blocked.io".equals(call.getArgument(0))) {
                throw new IllegalArgumentException("Email domain blocked.io is not allowed");
            }
            return null;
        }).when(emailDomainPolicy).ensureEmailAllowed(anyString());
        doAnswer(call -> {
            if ("boom@acme.io".equals(call.getArgument(0))) {
                throw new RuntimeException("SMTP down");
            }
            return null;
        }).when(emailService).sendInvitationEmail(anyString(), anyString());

        InviteUsersResult result = invitationService().inviteUsers(List.of(
                " a@acme.io ", "not-an-email", "A@acme.io", "taken@acme.io", "x@blocked.io", "boom@acme.io", "b@acme.io"));

        assertThat(result.invitations()).extracting(InvitationResponse::getEmail)
                .containsExactly("a@acme.io", "b@acme.io");
        assertThat(result.errors()).extracting(MutationError::getField).containsExactly(
                List.of("emails", "1"), List.of("emails", "2"), List.of("emails", "3"), List.of("emails", "4"),
                List.of("emails", "5"));
        assertThat(result.errors()).extracting(MutationError::getMessage).containsExactly(
                "Invalid email format",
                "Listed twice",
                "User with email taken@acme.io already exists in tenant",
                "Email domain blocked.io is not allowed",
                "Could not send the invitation. Please try again.");
        // The one whose email failed was saved first: it must not stay behind as a pending invitation.
        verify(invitationRepository).delete(argThat((Invitation invitation) -> "boom@acme.io".equals(invitation.getEmail())));
        verify(invitationRepository, times(1)).delete(any(Invitation.class));
    }

    @Test
    @DisplayName("the email carries a token only its hash is stored for, never the id the tenant can read")
    void emailCarriesTheAcceptToken() {
        when(invitationRepository.save(any(Invitation.class))).thenAnswer(call -> call.getArgument(0));

        InviteUsersResult result = invitationService().inviteUsers(List.of("a@acme.io", "b@acme.io"));

        ArgumentCaptor<String> tokens = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Invitation> saved = ArgumentCaptor.forClass(Invitation.class);
        verify(emailService, times(2)).sendInvitationEmail(anyString(), tokens.capture());
        verify(invitationRepository, times(2)).save(saved.capture());
        assertThat(tokens.getAllValues()).doesNotHaveDuplicates().allSatisfy(token -> assertThat(token).hasSize(43));
        assertThat(tokens.getAllValues())
                .doesNotContainAnyElementsOf(result.invitations().stream().map(InvitationResponse::getId).toList());
        assertThat(saved.getAllValues()).extracting(Invitation::getAcceptTokenHash)
                .containsExactly(InvitationAcceptToken.hash(tokens.getAllValues().get(0)),
                        InvitationAcceptToken.hash(tokens.getAllValues().get(1)));
    }

    @Test
    @DisplayName("an address with an open invitation is refused, saying whether that invitation expired")
    void openInvitationIsRefused() {
        Instant now = Instant.now();
        when(invitationRepository.findAllByEmailAndStatus("live@acme.io", InvitationStatus.PENDING))
                .thenReturn(List.of(Invitation.builder().email("live@acme.io").expiresAt(now.plusSeconds(3600)).build()));
        when(invitationRepository.findAllByEmailAndStatus("old@acme.io", InvitationStatus.PENDING))
                .thenReturn(List.of(Invitation.builder().email("old@acme.io").expiresAt(now.minusSeconds(3600)).build()));

        InviteUsersResult result = invitationService().inviteUsers(List.of("Live@acme.io", "old@acme.io"));

        assertThat(result.invitations()).isEmpty();
        assertThat(result.errors()).extracting(MutationError::getMessage)
                .containsExactly("Already invited", "Already invited and expired: resend that invitation");
        verify(invitationRepository, never()).save(any());
        verify(emailService, never()).sendInvitationEmail(anyString(), anyString());
    }

    @Test
    @DisplayName("an invalid email never reaches the domain policy or the repository")
    void invalidEmailIsNotSent() {
        InviteUsersResult result = invitationService().inviteUsers(List.of("jane@", ""));

        assertThat(result.invitations()).isEmpty();
        assertThat(result.errors()).hasSize(2);
        verify(emailDomainPolicy, never()).ensureEmailAllowed(anyString());
        verify(invitationRepository, never()).save(any());
    }

    @Test
    void inviteUsers_mistypedEmail_recordsNoEvent() {
        invitationService().inviteUsers(List.of("not-an-email"));

        verify(auditRecorder, never()).record(any(AuditEntry.class));
    }

    @Test
    void inviteUsers_emailAlreadyInvited_recordsTheRefusalWithTheLowercaseEmailAndItsReason() {
        when(invitationRepository.findAllByEmailAndStatus("live@acme.io", InvitationStatus.PENDING))
                .thenReturn(List.of(Invitation.builder().email("live@acme.io")
                        .expiresAt(Instant.now().plusSeconds(3600)).build()));

        invitationService().inviteUsers(List.of("Live@acme.io"));

        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditRecorder).record(entry.capture());
        assertThat(entry.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getReason,
                        AuditEntry::getTargetName)
                .containsExactly(INVITATION_CREATE, AuditOutcome.REFUSED, "Already invited", "live@acme.io");
    }

    @Test
    void inviteUsers_emailRefusedWhileSending_isNotRecordedASecondTime() {
        doThrow(new IllegalArgumentException("Email domain blocked.io is not allowed"))
                .when(emailDomainPolicy).ensureEmailAllowed("x@blocked.io");

        invitationService().inviteUsers(List.of("x@blocked.io"));

        verify(auditRecorder, never()).record(any());
    }
}
