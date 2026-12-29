package com.openframe.api.service.ticket;

import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.TicketFilterInput;
import com.openframe.api.dto.ticket.UpdateTicketInput;
import com.openframe.api.exception.ticket.TicketRequesterRefusedException;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.ticket.RequesterPerson;
import com.openframe.data.document.ticket.RequesterSource;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketServiceRequesterTest {

    private static final String TICKET_ID = "ticket-1";
    private static final String REQUESTER_ID = "profile-annie";
    private static final String OLD_REQUESTER_ID = "profile-bob";
    private static final String CUSTOMER = "org-1";
    private static final String NEW_CUSTOMER = "org-2";
    private static final String MACHINE_ID = "machine-1";
    private static final AuthPrincipal ADMIN = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();
    private static final AuthPrincipal DEVICE =
            AuthPrincipal.builder().id("agent-1").machineId(MACHINE_ID).actorType(ActorType.AGENT).build();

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
    @Mock private AuditedMethodRunner auditedMethodRunner;
    @Mock private AuditRecorder auditRecorder;
    @Mock private TicketRequesters ticketRequesters;
    @Captor private ArgumentCaptor<Ticket> ticketCaptor;
    @Captor private ArgumentCaptor<List<AuditEntry>> entriesCaptor;

    private TicketService service;
    private Ticket ticket;

    @BeforeEach
    void setUp() {
        service = new TicketService(ticketRepository, ticketNumberService, ticketTagService, ticketIdsForFilter,
                ticketQueryFilterMapper, machineRepository, organizationRepository, userRepository, assignmentService,
                ticketLifecycleService, ticketResolverStamp, clientOwnerScopeResolver, List.of(),
                new ApiAudit(auditedMethodRunner, auditRecorder, mock(TagRepository.class),
                        mock(KnowledgeBaseItemRepository.class), mock(IntegratedToolRepository.class),
                        mock(ToolConnectionRepository.class), machineRepository),
                ticketRequesters);
        ticket = Ticket.builder().id(TICKET_ID).organizationId(CUSTOMER).build();
    }

    @Test
    void createTicket_requesterAndDevice_checkedAgainstTheCustomerOfTheDeviceInOneSave() {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine()));
        stubCustomer(CUSTOMER);
        stubSave();
        setsRequesterWhenAtCustomer(CUSTOMER, null);
        CreateTicketInput input = CreateTicketInput.builder().title("Printer").deviceId(MACHINE_ID)
                .requesterId(REQUESTER_ID).build();

        // execution
        service.createTicket(ADMIN, input);

        // verifications
        verify(ticketRepository).save(ticketCaptor.capture());
        assertThat(ticketCaptor.getValue().getRequesterPerson()).isEqualTo(picked());
    }

    @Test
    void createTicket_requesterRefused_nothingSaved() {
        // setup
        doThrow(TicketRequesterRefusedException.otherCustomer()).when(ticketRequesters)
                .apply(any(Ticket.class), eq(REQUESTER_ID), eq(null));
        CreateTicketInput input = CreateTicketInput.builder().title("Printer").requesterId(REQUESTER_ID).build();

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> service.createTicket(ADMIN, input));

        // verifications
        assertThat(refused.getMessage()).contains("at this customer");
        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    void createTicket_deviceSendsARequester_forbiddenBeforeAnythingElse() {
        // setup
        CreateTicketInput input = CreateTicketInput.builder().title("Printer").requesterId(REQUESTER_ID).build();

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> service.createTicket(DEVICE, input));

        // verifications
        assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.TICKET_REQUESTER_FORBIDDEN);
        assertThat(refused.getMessage()).contains("Only a technician");
        verifyNoInteractions(ticketNumberService, ticketRepository, ticketRequesters);
    }

    @Test
    void createTicket_faeForm_requesterRuleNotAsked() {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine()));
        stubCustomer(CUSTOMER);
        stubSave();
        CreateTicketInput input = CreateTicketInput.builder().title("Printer").build();

        // execution
        Ticket created = service.createTicket(DEVICE, input);

        // verifications
        assertThat(created.getRequesterPerson()).isNull();
        verifyNoInteractions(ticketRequesters);
    }

    @Test
    void createTicketFromDialog_fae_requesterRuleNotAsked() {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine()));
        stubCustomer(CUSTOMER);
        stubSave();

        // execution
        service.createTicketFromDialog(DEVICE);

        // verifications
        verifyNoInteractions(ticketRequesters);
    }

    @Test
    void createEscalationTicket_fae_requesterRuleNotAsked() {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine()));
        stubCustomer(CUSTOMER);
        stubSave();

        // execution
        service.createEscalationTicket(DEVICE, "Printer", "It is offline");

        // verifications
        verifyNoInteractions(ticketRequesters);
    }

    @Test
    void updateTicket_requesterAndNewCustomer_checkedAgainstTheNewCustomerInOneSave() {
        // setup
        stubStored();
        stubCustomer(NEW_CUSTOMER);
        setsRequesterWhenAtCustomer(NEW_CUSTOMER, CUSTOMER);
        UpdateTicketInput input = UpdateTicketInput.builder().id(TICKET_ID).organizationId(NEW_CUSTOMER)
                .requesterId(REQUESTER_ID).build();

        // execution
        service.updateTicket(ADMIN, TICKET_ID, input);

        // verifications
        verify(ticketRepository).save(ticketCaptor.capture());
        assertThat(ticketCaptor.getValue())
                .extracting(Ticket::getOrganizationId, Ticket::getRequesterPerson)
                .containsExactly(NEW_CUSTOMER, picked());
    }

    @Test
    void updateTicket_requesterRefused_nothingSaved() {
        // setup
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));
        doThrow(TicketRequesterRefusedException.notEligible()).when(ticketRequesters).apply(ticket, REQUESTER_ID, CUSTOMER);
        UpdateTicketInput input = UpdateTicketInput.builder().id(TICKET_ID).requesterId(REQUESTER_ID).build();

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> service.updateTicket(ADMIN, TICKET_ID, input));

        // verifications
        assertThat(refused.getMessage()).contains("cannot be a requester");
        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    void updateTicket_requesterSet_recordedWithTheIdsBeforeAndAfter() {
        // setup
        stubStored();
        ticket.setRequesterPerson(RequesterPerson.of(OLD_REQUESTER_ID, RequesterSource.EMAIL_SENDER));
        setsRequesterWhenAtCustomer(CUSTOMER, CUSTOMER);
        UpdateTicketInput input = UpdateTicketInput.builder().id(TICKET_ID).requesterId(REQUESTER_ID).build();

        // execution
        service.updateTicket(ADMIN, TICKET_ID, input);

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getChanges)
                .containsExactly(tuple(AuditAction.TICKET_REQUESTER_SET, TICKET_ID,
                        Map.of("requesterId", new AuditChange(OLD_REQUESTER_ID, REQUESTER_ID))));
    }

    @Test
    void updateTicket_requesterClearedByANewCustomer_recordedAsUnlinked() {
        // setup
        stubStored();
        stubCustomer(NEW_CUSTOMER);
        ticket.setRequesterPerson(RequesterPerson.of(OLD_REQUESTER_ID, RequesterSource.EMAIL_SENDER));
        doAnswer(_ -> {
            ticket.setRequesterPerson(null);
            return null;
        }).when(ticketRequesters).apply(ticket, null, CUSTOMER);
        UpdateTicketInput input = UpdateTicketInput.builder().id(TICKET_ID).organizationId(NEW_CUSTOMER).build();

        // execution
        service.updateTicket(ADMIN, TICKET_ID, input);

        // verifications
        verify(auditRecorder).recordAllWithoutLoadingTargets(entriesCaptor.capture());
        assertThat(entriesCaptor.getValue())
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getChanges)
                .containsExactly(tuple(AuditAction.TICKET_REQUESTER_UNLINK, TICKET_ID,
                        Map.of("requesterId", new AuditChange(OLD_REQUESTER_ID, null))));
    }

    @Test
    void updateTicket_requesterUnchanged_noRequesterRow() {
        // setup
        stubStored();
        ticket.setRequesterPerson(picked());
        UpdateTicketInput input = UpdateTicketInput.builder().id(TICKET_ID).title("Printer").requesterId(REQUESTER_ID).build();

        // execution
        service.updateTicket(ADMIN, TICKET_ID, input);

        // verifications
        verify(ticketRequesters).apply(ticket, REQUESTER_ID, CUSTOMER);
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void updateTicket_device_refusedAsToday() {
        // setup
        UpdateTicketInput input = UpdateTicketInput.builder().id(TICKET_ID).requesterId(REQUESTER_ID).build();

        // execution
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> service.updateTicket(DEVICE, TICKET_ID, input));

        // verifications
        assertThat(refused.getMessage()).contains("requires ADMIN access");
        verifyNoInteractions(ticketRepository, ticketRequesters);
    }

    @Test
    void unlinkRequesterFromTicket_requesterSet_clearedAndSavedCustomerKept() {
        // setup
        stubStored();
        ticket.setRequesterPerson(picked());
        doAnswer(_ -> {
            ticket.setRequesterPerson(null);
            return null;
        }).when(ticketRequesters).clear(ticket);

        // execution
        Ticket result = service.unlinkRequesterFromTicket(ADMIN, TICKET_ID);

        // verifications
        verify(ticketRepository).save(ticketCaptor.capture());
        assertThat(ticketCaptor.getValue())
                .extracting(Ticket::getRequesterPerson, Ticket::getOrganizationId)
                .containsExactly(null, CUSTOMER);
        assertThat(result).isSameAs(ticket);
    }

    @Test
    void unlinkRequesterFromTicket_noRequester_ticketReturnedWithoutASave() {
        // setup
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));

        // execution
        Ticket result = service.unlinkRequesterFromTicket(ADMIN, TICKET_ID);

        // verifications
        assertThat(result).isSameAs(ticket);
        verify(ticketRequesters).clear(ticket);
        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    void unlinkRequesterFromTicket_turnedOff_refusedAndNotSaved() {
        // setup
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));
        doThrow(TicketRequesterRefusedException.disabled()).when(ticketRequesters).clear(ticket);

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> service.unlinkRequesterFromTicket(ADMIN, TICKET_ID));

        // verifications
        assertThat(refused.getMessage()).contains("not turned on");
        verify(ticketRepository, never()).save(any(Ticket.class));
    }

    @Test
    void unlinkRequesterFromTicket_device_refusedAsTheOtherUnlinks() {
        // setup

        // execution
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> service.unlinkRequesterFromTicket(DEVICE, TICKET_ID));

        // verifications
        assertThat(refused.getMessage()).contains("requires ADMIN access");
        verifyNoInteractions(ticketRepository, ticketRequesters);
    }

    @Test
    void getTickets_deviceFiltersByRequester_forbidden() {
        // setup
        TicketFilterInput filter = TicketFilterInput.builder().requesterIds(List.of(REQUESTER_ID)).build();

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> service.getTickets(DEVICE, filter, null, null, null));

        // verifications
        assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.TICKET_REQUESTER_FORBIDDEN);
        assertThat(refused.getMessage()).contains("Only a technician");
        verifyNoInteractions(ticketRepository);
    }

    @Test
    void requireCreationReferences_requesterNotAllowed_refusedForTheCustomerOfTheDevice() {
        // setup
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine()));
        stubCustomer(CUSTOMER);
        doThrow(TicketRequesterRefusedException.notFound(REQUESTER_ID)).when(ticketRequesters)
                .requireAllowed(REQUESTER_ID, CUSTOMER);
        CreateTicketInput input = CreateTicketInput.builder().deviceId(MACHINE_ID).requesterId(REQUESTER_ID).build();

        // execution
        TicketRequesterRefusedException refused = assertThrows(TicketRequesterRefusedException.class,
                () -> service.requireCreationReferences(input));

        // verifications
        assertThat(refused.getMessage()).contains(REQUESTER_ID);
        verifyNoInteractions(ticketRepository, ticketNumberService);
    }

    private void stubStored() {
        when(ticketRepository.findById(TICKET_ID)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(ticket)).thenReturn(ticket);
    }

    private void stubSave() {
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private void stubCustomer(String organizationId) {
        Organization organization = Organization.builder().organizationId(organizationId).name("Contoso").build();
        when(organizationRepository.findByOrganizationId(organizationId)).thenReturn(Optional.of(organization));
    }

    private void setsRequesterWhenAtCustomer(String organizationId, String organizationIdBefore) {
        doAnswer(invocation -> {
            Ticket changed = invocation.getArgument(0);
            assertThat(changed.getOrganizationId()).isEqualTo(organizationId);
            changed.setRequesterPerson(picked());
            return null;
        }).when(ticketRequesters).apply(any(Ticket.class), eq(REQUESTER_ID), eq(organizationIdBefore));
    }

    private static RequesterPerson picked() {
        return RequesterPerson.of(REQUESTER_ID, RequesterSource.TECHNICIAN_PICK);
    }

    private static Machine machine() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setOrganizationId(CUSTOMER);
        return machine;
    }
}
