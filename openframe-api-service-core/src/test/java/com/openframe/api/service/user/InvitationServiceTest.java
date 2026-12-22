package com.openframe.api.service.user;

import com.openframe.data.service.TenantIdProvider;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.dto.invitation.CreateInvitationRequest;
import com.openframe.api.dto.invitation.InvitationResponse;
import com.openframe.api.dto.shared.MutationError;
import com.openframe.api.mapper.InvitationMapper;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.processor.InvitationProcessor;
import com.openframe.api.service.user.InvitationService.InviteUsersResult;
import com.openframe.core.email.EmailDomainPolicy;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.user.Invitation;
import com.openframe.data.document.user.InvitationStatus;
import com.openframe.data.repository.user.InvitationRepository;
import com.openframe.notification.mail.service.EmailService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvitationServiceTest {

    private static final Instant EXPIRED_AT = Instant.parse("2020-01-01T00:00:00Z");

    @Mock private InvitationRepository invitationRepository;
    @Mock private InvitationMapper invitationMapper;
    @Mock private EmailService emailService;
    @Mock private UserService userService;
    @Mock private InvitationProcessor invitationProcessor;
    @Mock private EmailDomainPolicy emailDomainPolicy;
    @Mock private UserAccessService userAccessService;
    @Mock private AccessSettingsService accessSettingsService;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private ApiServiceAudit apiServiceAudit;
    @InjectMocks private InvitationService invitationService;

    @Test
    void createInvitation_emailWithCapitalsOfAnExistingUser_refusesWithTheLowercaseAddress() {
        when(userService.existsActiveUserByEmail("bob@acme.com")).thenReturn(true);

        assertThatThrownBy(() -> invitationService.createInvitation(
                CreateInvitationRequest.builder().email("Bob@Acme.com").build()))
                .isInstanceOf(ConflictException.class)
                .hasMessage("User with email bob@acme.com already exists in tenant");
    }

    @Test
    void inviteUsers_userWhoJoinedWithTheInvitationStillPending_isRefusedAsAnExistingUser() {
        when(userService.existsActiveUserByEmail("bob@acme.com")).thenReturn(true);
        lenient().when(invitationRepository.findAllByEmailAndStatus("bob@acme.com", InvitationStatus.PENDING))
                .thenReturn(List.of(Invitation.builder().email("bob@acme.com").expiresAt(EXPIRED_AT).build()));
        when(apiServiceAudit.inviteUser(eq("bob@acme.com"), any()))
                .thenAnswer(call -> call.<Supplier<InvitationResponse>>getArgument(1).get());

        InviteUsersResult result = invitationService.inviteUsers(List.of("bob@acme.com"));

        assertThat(result.errors()).extracting(MutationError::getMessage)
                .containsExactly("User with email bob@acme.com already exists in tenant");
        verify(apiServiceAudit, never()).recordInvitationRefused(any(), any());
    }

    @Test
    void inviteUsers_alreadyInvitedEmailListedTwice_recordsOneRefusal() {
        when(userService.existsActiveUserByEmail("live@acme.io")).thenReturn(false);
        when(invitationRepository.findAllByEmailAndStatus("live@acme.io", InvitationStatus.PENDING))
                .thenReturn(List.of(Invitation.builder().email("live@acme.io").expiresAt(EXPIRED_AT).build()));

        InviteUsersResult result = invitationService.inviteUsers(List.of("live@acme.io", "Live@acme.io"));

        assertThat(result.errors()).extracting(MutationError::getMessage)
                .containsExactly("Already invited and expired: resend that invitation", "Listed twice");
        verify(apiServiceAudit).recordInvitationRefused("live@acme.io", "Already invited and expired: resend that invitation");
    }

    @Test
    void inviteUsers_emailWithCapitals_namesTheEventByTheLowercaseEmail() {
        givenNoUserAndNoOpenInvitation();

        invitationService.inviteUsers(List.of("Bob@Acme.com"));

        verify(apiServiceAudit).inviteUser(eq("Bob@Acme.com"), any());
    }

    private void givenNoUserAndNoOpenInvitation() {
        when(userService.existsActiveUserByEmail("bob@acme.com")).thenReturn(false);
        when(invitationRepository.findAllByEmailAndStatus("bob@acme.com", InvitationStatus.PENDING))
                .thenReturn(List.of());
    }
}
