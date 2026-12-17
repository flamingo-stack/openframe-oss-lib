package com.openframe.api.service.user;

import com.openframe.api.dto.Role;
import com.openframe.api.dto.invitation.CreateInvitationRequest;
import com.openframe.api.mapper.InvitationMapper;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.MemberAssignment;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.service.processor.InvitationProcessor;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.email.EmailDomainPolicy;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.user.Invitation;
import com.openframe.data.document.user.InvitationStatus;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.repository.user.InvitationRepository;
import com.openframe.notification.mail.service.EmailService;
import com.openframe.security.access.CustomerScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The access an invitation carries: today's Admin while roles are off, the tenant's default or the requested
 * role once they are on, and the same access on a resend.
 */
class InvitationAccessTest {

    private static final MemberAssignment READ_ONLY =
            MemberAssignment.of("READ_ONLY", CustomerScope.allCustomers());

    private final InvitationRepository invitationRepository = mock(InvitationRepository.class);
    private final UserService userService = mock(UserService.class);
    private final UserAccessService userAccessService = mock(UserAccessService.class);
    private final AccessSettingsService accessSettingsService = mock(AccessSettingsService.class);
    private InvitationService service;

    @BeforeEach
    void setUp() {
        InvitationMapper mapper = new InvitationMapper();
        ReflectionTestUtils.setField(mapper, "ttl", Duration.ofHours(24));
        when(invitationRepository.save(any(Invitation.class))).thenAnswer(call -> call.getArgument(0));
        when(invitationRepository.findAllByEmailAndStatus(any(), any())).thenReturn(List.of());
        service = new InvitationService(invitationRepository, mapper, mock(EmailService.class), userService,
                mock(InvitationProcessor.class), mock(EmailDomainPolicy.class),
                mock(AuditedMethodRunner.class, CALLS_REAL_METHODS), mock(AuditRecorder.class), userAccessService,
                accessSettingsService);
    }

    @Test
    void rolesOff_inviteeGetsTodaysAdmin_noAssignment() {
        when(accessSettingsService.defaultAssignment()).thenReturn(Optional.empty());

        service.inviteUsers(List.of("a@acme.io"));

        Invitation saved = savedInvitations(1).getFirst();
        assertThat(saved.getRoles()).containsExactly(UserRole.ADMIN);
        assertThat(saved.getAccess()).isNull();
    }

    @Test
    void rolesOn_noRoleSent_tenantDefault_noLegacyAdmin() {
        when(accessSettingsService.defaultAssignment())
                .thenReturn(Optional.of(MemberAssignment.of("TECHNICIAN", CustomerScope.allCustomers())));

        service.inviteUsers(List.of("a@acme.io"));

        Invitation saved = savedInvitations(1).getFirst();
        assertThat(saved.getAccess().getRoleId()).isEqualTo("TECHNICIAN");
        assertThat(saved.getAccess().getScope().getType()).isEqualTo(ScopeType.ALL);
        assertThat(saved.getRoles()).isEmpty();
    }

    @Test
    void requestedRole_checkedOnce_givenToEveryInvitee() {
        when(userAccessService.requireAssignable("READ_ONLY", CustomerScope.allCustomers())).thenReturn(READ_ONLY);

        service.inviteUsers(List.of("a@acme.io", "b@acme.io"), READ_ONLY);

        verify(userAccessService, times(1)).requireAssignable(any(), any());
        assertThat(savedInvitations(2)).allSatisfy(invitation -> {
            assertThat(invitation.getAccess().getRoleId()).isEqualTo("READ_ONLY");
            assertThat(invitation.getRoles()).isEmpty();
        });
    }

    @Test
    void restCreateWithRoles_keepsThemWhateverTheDefault() {
        when(accessSettingsService.defaultAssignment())
                .thenReturn(Optional.of(MemberAssignment.of("TECHNICIAN", CustomerScope.allCustomers())));

        service.createInvitation(CreateInvitationRequest.builder().email("a@acme.io").roles(List.of(Role.ADMIN)).build());

        Invitation saved = savedInvitations(1).getFirst();
        assertThat(saved.getRoles()).containsExactly(UserRole.ADMIN);
        assertThat(saved.getAccess()).isNull();
    }

    @Test
    void resend_keepsTheAccess() {
        AccessAssignment access = AccessAssignment.builder().roleId("READ_ONLY")
                .scope(ScopeAssignment.allCustomers()).build();
        Invitation expired = Invitation.builder().id("old").email("a@acme.io").roles(List.of()).access(access)
                .status(InvitationStatus.PENDING).expiresAt(Instant.now().minusSeconds(60)).build();
        when(invitationRepository.findById("old")).thenReturn(Optional.of(expired));

        service.renewInvitation("old");

        Invitation renewed = savedInvitations(2).getFirst();
        assertThat(renewed.getAccess()).isEqualTo(access);
        assertThat(renewed.getRoles()).isEmpty();
    }

    private List<Invitation> savedInvitations(int count) {
        ArgumentCaptor<Invitation> saved = ArgumentCaptor.forClass(Invitation.class);
        verify(invitationRepository, times(count)).save(saved.capture());
        return saved.getAllValues();
    }
}
