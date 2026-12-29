package com.openframe.client.service;

import com.openframe.client.dto.agent.AgentRegistrationRequest;
import com.openframe.client.dto.agent.AgentRegistrationResponse;
import com.openframe.client.exception.AgentRegistrationSecretValidationErrorException;
import com.openframe.client.exception.AgentRegistrationSecretValidationException;
import com.openframe.client.exception.InvalidClientSecretException;
import com.openframe.client.service.agentregistration.AgentRegistrationClientFeatureFlagsService;
import com.openframe.client.service.agentregistration.AgentRegistrationClientUpdateService;
import com.openframe.client.service.agentregistration.AgentRegistrationService;
import com.openframe.client.service.agentregistration.AgentRegistrationToolInstallationService;
import com.openframe.client.service.agentregistration.AgentSecretGenerator;
import com.openframe.client.service.agentregistration.MachineIdGenerator;
import com.openframe.client.service.agentregistration.OrganizationIdResolver;
import com.openframe.client.service.agentregistration.RegistrationTagAssignmentService;
import com.openframe.client.service.agentregistration.processor.AgentRegistrationProcessor;
import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.auth.AgentAudit.Registration;
import com.openframe.client.service.installer.RegistrationTicketService;
import com.openframe.client.service.validator.AgentRegistrationSecretValidator;
import com.openframe.client.service.validator.ClientSecretValidator;
import com.openframe.client.service.validator.RegistrationCredential;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.device.EnrolledVia;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.oauth.OAuthClient;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.oauth.OAuthClientRepository;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.rmm.DeletedMachineCleanup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static com.openframe.data.document.audit.AuditAction.DEVICE_REGISTER_FAIL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentRegistrationServiceTicketTest {

    private static final String TICKET_VALUE = "Abcdefghijklmnopqrstuvwxyz012345";
    private static final String TENANT_KEY_VALUE = "tenant-key-value";
    private static final String MACHINE_ID = "test-machine-id";
    private static final String CLIENT_SECRET = "01234567890123456789012345678912";
    private static final String TICKET_ID = "ticket-1";
    private static final String CODE_ID = "code-1";
    private static final String TICKET_ORGANIZATION_ID = "org-of-the-ticket";
    private static final String CLAIMED_ORGANIZATION_ID = "org-claimed";
    private static final String ISSUED_BY = "admin-1";
    private static final String SECRET_ID = "secret-1";
    private static final RegistrationCredential.Ticket TICKET =
            new RegistrationCredential.Ticket(TICKET_ID, CODE_ID, TICKET_ORGANIZATION_ID, ISSUED_BY);
    private static final RegistrationCredential.TenantKey TENANT_KEY = new RegistrationCredential.TenantKey(SECRET_ID);

    @Mock
    private OAuthClientRepository oauthClientRepository;
    @Mock
    private MachineRepository machineRepository;
    @Mock
    private MachineWriter machineWriter;
    @Mock
    private OrganizationIdResolver organizationIdResolver;
    @Mock
    private AgentRegistrationSecretValidator agentRegistrationSecretValidator;
    @Mock
    private ClientSecretValidator clientSecretValidator;
    @Mock
    private AgentSecretGenerator agentSecretGenerator;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private MachineIdGenerator machineIdGenerator;
    @Mock
    private AgentRegistrationToolInstallationService agentRegistrationToolInstallationService;
    @Mock
    private AgentRegistrationProcessor agentRegistrationProcessor;
    @Mock
    private RegistrationTagAssignmentService registrationTagAssignmentService;
    @Mock
    private InstalledAgentService installedAgentService;
    @Mock
    private ToolConnectionService toolConnectionService;
    @Mock
    private AgentRegistrationClientFeatureFlagsService agentRegistrationClientFeatureFlagsService;
    @Mock
    private AgentRegistrationClientUpdateService agentRegistrationClientUpdateService;
    @Mock
    private AgentAudit agentAudit;
    @Mock
    private Registration registration;
    @Mock
    private DeletedMachineCleanup deletedMachineCleanup;
    @Mock
    private RegistrationTicketService registrationTicketService;

    @Captor
    private ArgumentCaptor<Machine> machineCaptor;
    @Captor
    private ArgumentCaptor<MachineUpdate> machineUpdateCaptor;

    @InjectMocks
    private AgentRegistrationService service;

    private AgentRegistrationRequest request;
    private OAuthClient client;
    private Machine existingMachine;

    @BeforeEach
    void setUp() {
        request = new AgentRegistrationRequest();
        request.setHostname("test-hostname");
        request.setOrganizationId(CLAIMED_ORGANIZATION_ID);
        request.setOsType("WINDOWS");
        request.setAgentVersion("1.0.0");
        client = new OAuthClient();
        client.setMachineId(MACHINE_ID);
        client.setClientId("agent_" + MACHINE_ID);
        client.setRoles(new String[]{"AGENT"});
        existingMachine = new Machine();
        existingMachine.setMachineId(MACHINE_ID);
        existingMachine.setOrganizationId(TICKET_ORGANIZATION_ID);
    }

    @Test
    void register_ticket_usedUpBeforeTheClientAndTheMachineAreSaved() {
        // setup
        stubTicketAccepted();
        stubMachineSaved();

        // execution
        service.register(TICKET_VALUE, request);

        // verifications
        InOrder order = inOrder(registrationTicketService, oauthClientRepository, machineRepository);
        order.verify(registrationTicketService).use(TICKET);
        order.verify(oauthClientRepository).save(any(OAuthClient.class));
        order.verify(machineRepository).save(any(Machine.class));
    }

    @Test
    void register_ticket_machineSavedUnderTheTicketOrganization() {
        // setup
        stubTicketAccepted();
        stubMachineSaved();

        // execution
        service.register(TICKET_VALUE, request);

        // verifications
        verify(machineRepository).save(machineCaptor.capture());
        assertThat(machineCaptor.getValue().getOrganizationId()).isEqualTo(TICKET_ORGANIZATION_ID);
        verifyNoInteractions(organizationIdResolver);
    }

    @Test
    void register_ticket_machineStampedWithTheCodeAndItsIssuer() {
        // setup
        stubTicketAccepted();
        stubMachineSaved();

        // execution
        service.register(TICKET_VALUE, request);

        // verifications
        verify(machineRepository).save(machineCaptor.capture());
        assertThat(machineCaptor.getValue().getEnrolledVia()).isEqualTo(new EnrolledVia(CODE_ID, ISSUED_BY));
    }

    @Test
    void register_ticket_enrolmentCountedAndTicketKept() {
        // setup
        stubTicketAccepted();
        stubMachineSaved();

        // execution
        service.register(TICKET_VALUE, request);

        // verifications
        verify(registrationTicketService).countEnrolment(TICKET);
        verify(registrationTicketService, never()).giveBack(TICKET);
    }

    @Test
    void register_ticket_auditDetailsCarryTheCodeAndTicketIdsNotAKeyId() {
        // setup
        stubTicketAccepted();
        stubMachineSaved();

        // execution
        service.register(TICKET_VALUE, request);

        // verifications
        verify(agentAudit).register(eq(MACHINE_ID), eq(TICKET), eq(request), any());
        verify(registration).organizationResolved(CLAIMED_ORGANIZATION_ID, TICKET_ORGANIZATION_ID);
    }

    @Test
    void checkInitialKey_leavesTheTicketUnusedAndRecordsARefusal() {
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(agentRegistrationSecretValidator.validate("wrong")).thenThrow(
                new AgentRegistrationSecretValidationException(ErrorCode.INITIAL_KEY_INVALID, "Invalid initial key"));

        service.checkInitialKey(TICKET_VALUE, request);
        assertThrows(AgentRegistrationSecretValidationException.class, () -> service.checkInitialKey("wrong", request));

        verify(agentAudit).recordRegistrationRefused(DEVICE_REGISTER_FAIL, null, "Invalid initial key", request);
        verifyNoInteractions(registrationTicketService, machineRepository, oauthClientRepository);
    }

    @Test
    void checkInitialKey_withoutAnActiveKey_namesTheKey() {
        when(agentRegistrationSecretValidator.validate("any")).thenThrow(
                new AgentRegistrationSecretValidationErrorException("No active agent secret found"));

        AgentRegistrationSecretValidationException ex = assertThrows(
                AgentRegistrationSecretValidationException.class, () -> service.checkInitialKey("any", request));

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INITIAL_KEY_INVALID);
    }

    @Test
    void register_ticketTakenByAnotherDevice_throwsInitialKeyInvalidAndSavesNothing() {
        // setup
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(registrationTicketService.use(TICKET)).thenReturn(false);

        // execution
        AgentRegistrationSecretValidationException ex = assertThrows(AgentRegistrationSecretValidationException.class,
                () -> service.register(TICKET_VALUE, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Invalid initial key");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INITIAL_KEY_INVALID);
        verify(oauthClientRepository, never()).save(any(OAuthClient.class));
        verify(machineRepository, never()).save(any(Machine.class));
        verify(registrationTicketService, never()).countEnrolment(TICKET);
        verify(registrationTicketService, never()).giveBack(TICKET);
    }

    @Test
    void register_ticketTakenByAnotherDevice_refusalRecorded() {
        // setup
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(registrationTicketService.use(TICKET)).thenReturn(false);

        // execution
        assertThrows(AgentRegistrationSecretValidationException.class, () -> service.register(TICKET_VALUE, request));

        // verifications
        verify(agentAudit).recordRegistrationRefused(DEVICE_REGISTER_FAIL, null, "Invalid initial key", request);
    }

    @Test
    void register_clientCannotBeCreatedAfterTicketUse_ticketGivenBackAndErrorRethrown() {
        // setup
        stubTicketAccepted();
        when(oauthClientRepository.existsByMachineId(MACHINE_ID)).thenReturn(true);

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.register(TICKET_VALUE, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Failed to register client");
        verify(registrationTicketService).giveBack(TICKET);
        verify(registrationTicketService, never()).countEnrolment(TICKET);
    }

    @Test
    void register_machineSaveFailsAfterTicketUse_ticketGivenBackAndErrorRethrown() {
        // setup
        stubTicketAccepted();
        when(machineRepository.save(any(Machine.class))).thenThrow(new IllegalStateException("mongo is down"));

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.register(TICKET_VALUE, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("mongo is down");
        verify(registrationTicketService).giveBack(TICKET);
        verify(registrationTicketService, never()).countEnrolment(TICKET);
    }

    @Test
    void register_postProcessingFailsAfterTicketUse_ticketGivenBackAndErrorRethrown() {
        // setup
        stubTicketAccepted();
        stubMachineSaved();
        doThrow(new IllegalStateException("agent store is down"))
                .when(installedAgentService).addInstalledAgent(MACHINE_ID, "openframe-client", "1.0.0", false);

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.register(TICKET_VALUE, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("agent store is down");
        verify(registrationTicketService).giveBack(TICKET);
        verify(registrationTicketService, never()).countEnrolment(TICKET);
    }

    @Test
    void register_tenantKey_noTicketIsUsedOrCounted() {
        // setup
        stubTenantKeyAccepted();
        stubMachineSaved();

        // execution
        service.register(TENANT_KEY_VALUE, request);

        // verifications
        verifyNoInteractions(registrationTicketService);
    }

    @Test
    void register_tenantKey_machineSavedUnderTheResolvedOrganizationWithoutEnrolledVia() {
        // setup
        stubTenantKeyAccepted();
        stubMachineSaved();

        // execution
        service.register(TENANT_KEY_VALUE, request);

        // verifications
        verify(machineRepository).save(machineCaptor.capture());
        assertThat(machineCaptor.getValue())
                .extracting(Machine::getOrganizationId, Machine::getEnrolledVia)
                .containsExactly(CLAIMED_ORGANIZATION_ID, null);
    }

    @Test
    void register_tenantKey_auditDetailsCarryTheKeyIdOnly() {
        // setup
        stubTenantKeyAccepted();
        stubMachineSaved();

        // execution
        service.register(TENANT_KEY_VALUE, request);

        // verifications
        verify(agentAudit).register(eq(MACHINE_ID), eq(TENANT_KEY), eq(request), any());
    }

    @Test
    void reinstall_ticketFromAnUnknownMachine_throwsClientSecretInvalidAndLeavesTheTicketUnused() {
        // setup
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        InvalidClientSecretException ex = assertThrows(InvalidClientSecretException.class,
                () -> service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Invalid client secret");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CLIENT_SECRET_INVALID);
        verifyNoInteractions(registrationTicketService);
    }

    @Test
    void reinstall_ticketWithAWrongClientSecret_leavesTheTicketUnused() {
        // setup
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(client));
        doThrow(new InvalidClientSecretException(ErrorCode.CLIENT_SECRET_INVALID, "Invalid client secret"))
                .when(clientSecretValidator).validate(client, CLIENT_SECRET, AuditVia.REINSTALL);

        // execution
        InvalidClientSecretException ex = assertThrows(InvalidClientSecretException.class,
                () -> service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Invalid client secret");
        verifyNoInteractions(registrationTicketService);
        verifyNoInteractions(machineWriter);
    }

    @Test
    void reinstall_ticket_usedUpAfterTheSecretCheckAndBeforeTheMachineIsUpdated() {
        // setup
        stubReinstallWithTicket();

        // execution
        service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        InOrder order = inOrder(clientSecretValidator, registrationTicketService, machineWriter);
        order.verify(clientSecretValidator).validate(client, CLIENT_SECRET, AuditVia.REINSTALL);
        order.verify(registrationTicketService).use(TICKET);
        order.verify(machineWriter).update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class));
    }

    @Test
    void reinstall_ticket_machineMovedToTheTicketOrganizationAndStamped() {
        // setup
        existingMachine.setOrganizationId("org-before");
        stubReinstallWithTicket();
        Machine written = new Machine();

        // execution
        service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        verify(machineWriter).update(eq(MACHINE_ID), any(Criteria.class), machineUpdateCaptor.capture());
        machineUpdateCaptor.getValue().applyTo(written);
        assertThat(written)
                .extracting(Machine::getOrganizationId, Machine::getEnrolledVia)
                .containsExactly(TICKET_ORGANIZATION_ID, new EnrolledVia(CODE_ID, ISSUED_BY));
        verifyNoInteractions(organizationIdResolver);
    }

    @Test
    void reinstall_ticket_enrolmentCountedAndTicketKept() {
        // setup
        stubReinstallWithTicket();

        // execution
        service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        verify(registrationTicketService).countEnrolment(TICKET);
        verify(registrationTicketService, never()).giveBack(TICKET);
    }

    @Test
    void reinstall_ticket_auditDetailsCarryTheCodeAndTicketIdsNotAKeyId() {
        // setup
        stubReinstallWithTicket();

        // execution
        service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        verify(agentAudit).reinstall(eq(MACHINE_ID), eq(List.of("AGENT")), eq(TICKET), eq(request), any());
    }

    @Test
    void reinstall_ticketTakenByAnotherDevice_throwsInitialKeyInvalidAndUpdatesNothing() {
        // setup
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(client));
        when(registrationTicketService.use(TICKET)).thenReturn(false);

        // execution
        AgentRegistrationSecretValidationException ex = assertThrows(AgentRegistrationSecretValidationException.class,
                () -> service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Invalid initial key");
        verifyNoInteractions(machineWriter);
        verify(registrationTicketService, never()).countEnrolment(TICKET);
        verify(registrationTicketService, never()).giveBack(TICKET);
    }

    @Test
    void reinstall_machineUpdateFailsAfterTicketUse_ticketGivenBackAndErrorRethrown() {
        // setup
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(client));
        when(registrationTicketService.use(TICKET)).thenReturn(true);
        when(machineRepository.findOnPrimaryByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingMachine));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(Optional.empty());
        auditRunsTheReinstall();

        // execution
        ConflictException ex = assertThrows(ConflictException.class,
                () -> service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Device test-machine-id changed during reinstall. Try again.");
        verify(registrationTicketService).giveBack(TICKET);
        verify(registrationTicketService, never()).countEnrolment(TICKET);
    }

    @Test
    void reinstall_tenantKey_noTicketIsUsedOrCounted() {
        // setup
        when(agentRegistrationSecretValidator.validate(TENANT_KEY_VALUE)).thenReturn(TENANT_KEY);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(client));
        when(organizationIdResolver.resolve(CLAIMED_ORGANIZATION_ID)).thenReturn(TICKET_ORGANIZATION_ID);
        stubMachineUpdated();
        auditRunsTheReinstall();

        // execution
        service.reinstall(TENANT_KEY_VALUE, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        verifyNoInteractions(registrationTicketService);
    }

    @Test
    void register_ticketUseFails_errorRethrownAndTicketNotGivenBack() {
        // setup
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(registrationTicketService.use(TICKET)).thenThrow(new IllegalStateException("mongo is down"));

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.register(TICKET_VALUE, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("mongo is down");
        verify(oauthClientRepository, never()).save(any(OAuthClient.class));
        verify(machineRepository, never()).save(any(Machine.class));
        verify(registrationTicketService, never()).giveBack(TICKET);
        verify(registrationTicketService, never()).countEnrolment(TICKET);
    }

    @Test
    void register_jvmErrorAfterTicketUse_ticketGivenBackAndErrorRethrown() {
        // setup
        stubTicketAccepted();
        when(machineRepository.save(any(Machine.class))).thenThrow(new NoClassDefFoundError("missing class"));

        // execution
        NoClassDefFoundError ex = assertThrows(NoClassDefFoundError.class, () -> service.register(TICKET_VALUE, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("missing class");
        verify(registrationTicketService).giveBack(TICKET);
        verify(registrationTicketService, never()).countEnrolment(TICKET);
    }

    @Test
    void reinstall_ticketTakenByAnotherDevice_refusalRecordedForTheMachine() {
        // setup
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(client));
        when(registrationTicketService.use(TICKET)).thenReturn(false);

        // execution
        assertThrows(AgentRegistrationSecretValidationException.class,
                () -> service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request));

        // verifications
        verify(agentAudit).recordRegistrationRefused(DEVICE_REGISTER_FAIL, MACHINE_ID, "Invalid initial key", request);
    }

    @Test
    void reinstall_postProcessingFailsAfterTicketUse_ticketGivenBackAndErrorRethrown() {
        // setup
        stubReinstallWithTicket();
        doThrow(new IllegalStateException("tool store is down")).when(toolConnectionService).disconnectAll(MACHINE_ID);

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("tool store is down");
        verify(registrationTicketService).giveBack(TICKET);
        verify(registrationTicketService, never()).countEnrolment(TICKET);
    }

    @Test
    void reinstall_ticketUseFails_errorRethrownAndMachineNotUpdated() {
        // setup
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(client));
        when(registrationTicketService.use(TICKET)).thenThrow(new IllegalStateException("mongo is down"));

        // execution
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("mongo is down");
        verifyNoInteractions(machineWriter);
        verify(registrationTicketService, never()).giveBack(TICKET);
        verify(registrationTicketService, never()).countEnrolment(TICKET);
    }

    @Test
    void register_ticket_returnsTheCredentialsOfTheNewDevice() {
        // setup
        stubTicketAccepted();
        stubMachineSaved();
        when(agentSecretGenerator.generate()).thenReturn(CLIENT_SECRET);

        // execution
        AgentRegistrationResponse response = service.register(TICKET_VALUE, request);

        // verifications
        assertThat(response)
                .extracting(AgentRegistrationResponse::getMachineId, AgentRegistrationResponse::getClientId,
                        AgentRegistrationResponse::getClientSecret)
                .containsExactly(MACHINE_ID, "agent_" + MACHINE_ID, CLIENT_SECRET);
    }

    @Test
    void reinstall_ticket_returnsTheCredentialsOfTheDevice() {
        // setup
        stubReinstallWithTicket();

        // execution
        AgentRegistrationResponse response = service.reinstall(TICKET_VALUE, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        assertThat(response)
                .extracting(AgentRegistrationResponse::getMachineId, AgentRegistrationResponse::getClientId,
                        AgentRegistrationResponse::getClientSecret)
                .containsExactly(MACHINE_ID, "agent_" + MACHINE_ID, CLIENT_SECRET);
    }

    private void stubTicketAccepted() {
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(registrationTicketService.use(TICKET)).thenReturn(true);
        when(machineIdGenerator.generate()).thenReturn(MACHINE_ID);
        auditRunsTheRegistration();
    }

    private void stubTenantKeyAccepted() {
        when(agentRegistrationSecretValidator.validate(TENANT_KEY_VALUE)).thenReturn(TENANT_KEY);
        when(organizationIdResolver.resolve(CLAIMED_ORGANIZATION_ID)).thenReturn(CLAIMED_ORGANIZATION_ID);
        when(machineIdGenerator.generate()).thenReturn(MACHINE_ID);
        auditRunsTheRegistration();
    }

    private void stubMachineSaved() {
        when(machineRepository.save(any(Machine.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private void stubReinstallWithTicket() {
        when(agentRegistrationSecretValidator.validate(TICKET_VALUE)).thenReturn(TICKET);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(client));
        when(registrationTicketService.use(TICKET)).thenReturn(true);
        stubMachineUpdated();
        auditRunsTheReinstall();
    }

    private void auditRunsTheRegistration() {
        when(agentAudit.register(any(), any(), eq(request), any())).thenAnswer(call ->
                call.<Function<Registration, AgentRegistrationResponse>>getArgument(3).apply(registration));
    }

    private void auditRunsTheReinstall() {
        when(agentAudit.reinstall(eq(MACHINE_ID), any(), any(), eq(request), any())).thenAnswer(call ->
                call.<Function<Registration, AgentRegistrationResponse>>getArgument(4).apply(registration));
    }

    private void stubMachineUpdated() {
        when(machineRepository.findOnPrimaryByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingMachine));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class)))
                .thenAnswer(invocation -> Optional.of(new MachineWriteResult(existingMachine, updatedMachine(invocation.getArgument(2)))));
    }

    private static Machine updatedMachine(MachineUpdate update) {
        Machine updated = new Machine();
        updated.setMachineId(MACHINE_ID);
        update.applyTo(updated);
        return updated;
    }
}
