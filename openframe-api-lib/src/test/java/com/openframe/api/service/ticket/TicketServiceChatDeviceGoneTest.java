package com.openframe.api.service.ticket;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.ticket.ClientTicketOwner;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketCreationSource;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketServiceChatDeviceGoneTest {

    private static final String CALLER_MACHINE = "machine-caller";
    private static final String CHAT_MACHINE = "machine-chat-deleted";
    private static final String CHAT_CUSTOMER = "org-chat";
    private static final String CHAT_PERSON_ID = "profile-chat";
    private static final String TITLE = "Printer is offline";
    private static final String DESCRIPTION = "It stopped after the update";
    private static final AuthPrincipal SIGNED_IN_ON_ANOTHER_DEVICE = AuthPrincipal.builder()
            .id("agent-1")
            .actorType(ActorType.AGENT)
            .machineId(CALLER_MACHINE)
            .personId(CHAT_PERSON_ID)
            .build();

    @Mock private TicketRepository ticketRepository;
    @Mock private TicketNumberService ticketNumberService;
    @Mock private TicketTagService ticketTagService;
    @Mock private TicketIdsForFilter ticketIdsForFilter;
    @Mock private TicketQueryFilterMapper ticketQueryFilterMapper;
    @Mock private MachineRepository machineRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private UserRepository userRepository;
    @Mock private AssignmentService assignmentService;
    @Mock private TicketLifecycleService ticketLifecycleService;
    @Mock private TicketResolverStamp ticketResolverStamp;
    @Mock private ClientOwnerScopeResolver clientOwnerScopeResolver;
    @Mock private TicketRequesters ticketRequesters;
    @Mock private SignInMark signInMark;

    @InjectMocks private TicketService service;

    @Test
    void createTicketFromDialog_chatDeviceDeletedSince_ticketCreatedWithTheStoredOwnerAndNoDeviceFields() {
        // setup
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID);
        stubChatDeviceDeleted();
        stubChatCustomer();
        stubSave();

        // execution
        Ticket created = service.createTicketFromDialog(SIGNED_IN_ON_ANOTHER_DEVICE, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID));
        assertThat(created)
                .extracting(Ticket::getDeviceId, Ticket::getDeviceHostname, Ticket::getOrganizationId,
                        Ticket::getCreationSource, Ticket::getTicketNumber)
                .containsExactly(null, null, CHAT_CUSTOMER, TicketCreationSource.FAE_DIALOG, 7);
        verify(ticketLifecycleService).applyInitialStatus(created, TicketStatusKind.AI_ASSISTANCE);
        verify(ticketRepository).save(created);
    }

    @Test
    void createTicketFromDialog_chatDeviceDeletedSince_requesterStillFilledFromTheChatsPerson() {
        // setup
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID);
        stubChatDeviceDeleted();
        stubChatCustomer();
        stubSave();

        // execution
        Ticket created = service.createTicketFromDialog(SIGNED_IN_ON_ANOTHER_DEVICE, chatOwner);

        // verifications
        verify(ticketRequesters).fillFromSignIn(created, CHAT_PERSON_ID);
    }

    @Test
    void createTicketFromDialog_chatDeviceDeletedAndNoCustomerStored_ownerAndTicketWithoutACustomer() {
        // setup
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, null, CHAT_PERSON_ID);
        stubChatDeviceDeleted();
        stubSave();

        // execution
        Ticket created = service.createTicketFromDialog(SIGNED_IN_ON_ANOTHER_DEVICE, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, null, CHAT_PERSON_ID));
        assertThat(created)
                .extracting(Ticket::getDeviceId, Ticket::getOrganizationId, Ticket::getOrganizationName)
                .containsExactly(null, null, null);
        verifyNoInteractions(organizationRepository);
    }

    @Test
    void createTicketFromDialog_chatDeviceDeletedAndChatWithoutAPerson_ticketCreatedAndNoRequesterAsked() {
        // setup
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER);
        stubChatDeviceDeleted();
        stubChatCustomer();
        stubSave();

        // execution
        Ticket created = service.createTicketFromDialog(SIGNED_IN_ON_ANOTHER_DEVICE, chatOwner);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER));
        verify(ticketRequesters, never()).fillFromSignIn(any(Ticket.class), any(String.class));
    }

    @Test
    void createEscalationTicket_chatDeviceDeletedSince_escalatedWithTheStoredOwnerAndNoDeviceFields() {
        // setup
        ClientTicketOwner chatOwner = new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID);
        stubChatDeviceDeleted();
        stubChatCustomer();
        stubSave();

        // execution
        Ticket created = service.createEscalationTicket(SIGNED_IN_ON_ANOTHER_DEVICE, chatOwner, TITLE, DESCRIPTION);

        // verifications
        assertThat(created.getOwner()).isEqualTo(new ClientTicketOwner(CHAT_MACHINE, CHAT_CUSTOMER, CHAT_PERSON_ID));
        assertThat(created)
                .extracting(Ticket::getDeviceId, Ticket::getDeviceHostname, Ticket::getOrganizationId,
                        Ticket::getTitle, Ticket::getDescription)
                .containsExactly(null, null, CHAT_CUSTOMER, TITLE, DESCRIPTION);
        verify(ticketRequesters).fillFromSignIn(created, CHAT_PERSON_ID);
        verify(ticketLifecycleService).applyInitialStatus(created, TicketStatusKind.TECH_REQUIRED);
        verify(ticketRepository).save(created);
    }

    @Test
    void createTicketFromDialog_noChatOwnerAndCallersDeviceUnknown_refusedAsToday() {
        // setup
        ClientTicketOwner noChatOwner = null;
        when(ticketNumberService.getNextTicketNumber()).thenReturn(7);
        when(machineRepository.findByMachineId(CALLER_MACHINE)).thenReturn(Optional.empty());

        // execution
        DeviceNotFoundException refusal = assertThrows(DeviceNotFoundException.class,
                () -> service.createTicketFromDialog(SIGNED_IN_ON_ANOTHER_DEVICE, noChatOwner));

        // verifications
        assertThat(refusal.getMessage()).isEqualTo("Device not found by machineId: " + CALLER_MACHINE);
        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    private void stubChatDeviceDeleted() {
        when(ticketNumberService.getNextTicketNumber()).thenReturn(7);
        when(machineRepository.findByMachineId(CHAT_MACHINE)).thenReturn(Optional.empty());
    }

    private void stubChatCustomer() {
        Organization organization = new Organization();
        organization.setOrganizationId(CHAT_CUSTOMER);
        organization.setName("Customer of the chat");
        when(organizationRepository.findByOrganizationId(CHAT_CUSTOMER)).thenReturn(Optional.of(organization));
    }

    private void stubSave() {
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }
}
