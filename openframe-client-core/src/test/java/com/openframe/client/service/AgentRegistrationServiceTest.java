package com.openframe.client.service;

import com.openframe.client.dto.agent.AgentRegistrationRequest;
import com.openframe.client.dto.agent.AgentRegistrationResponse;
import com.openframe.client.dto.agent.AgentRegistrationTagInput;
import com.openframe.client.exception.AgentRegistrationSecretValidationException;
import com.openframe.client.exception.InvalidClientSecretException;
import com.openframe.client.service.agentregistration.*;
import com.openframe.client.service.agentregistration.processor.AgentRegistrationProcessor;
import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.auth.AgentAudit.Registration;
import com.openframe.client.service.validator.AgentRegistrationSecretValidator;
import com.openframe.client.service.installer.RegistrationTicketService;
import com.openframe.client.service.validator.ClientSecretValidator;
import com.openframe.client.service.validator.RegistrationCredential;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.oauth.OAuthClient;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.oauth.OAuthClientRepository;
import com.openframe.data.service.rmm.DeletedMachineCleanup;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.beans.BeanUtils;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REGISTER_FAIL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_AUTH_FAIL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AgentRegistrationServiceTest {

    @Mock
    private OAuthClientRepository oauthClientRepository;

    @Mock
    private MachineRepository machineRepository;

    @Mock
    private MachineWriter machineWriter;

    @Mock
    private RegistrationTagAssignmentService registrationTagAssignmentService;

    @Mock
    private InstalledAgentService installedAgentService;

    @Mock
    private OrganizationIdResolver organizationIdResolver;

    @Mock
    private AgentRegistrationSecretValidator agentRegistrationSecretValidator;

    @Mock
    private ClientSecretValidator clientSecretValidator;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AgentSecretGenerator agentSecretGenerator;

    @Mock
    private MachineIdGenerator machineIdGenerator;

    @Mock
    private AgentRegistrationToolInstallationService agentRegistrationToolInstallationService;

    @Mock
    private AgentRegistrationProcessor agentRegistrationProcessor;

    @Mock
    private ToolConnectionService toolConnectionService;

    @Mock
    private AgentRegistrationClientFeatureFlagsService agentRegistrationClientFeatureFlagsService;

    @Mock
    private AgentRegistrationClientUpdateService agentRegistrationClientUpdateService;

    @Mock
    private DeletedMachineCleanup deletedMachineCleanup;

    @Mock
    private AgentAudit agentAudit;

    @Mock
    private Registration registration;

    @Mock
    private RegistrationTicketService registrationTicketService;

    @Captor
    private ArgumentCaptor<OAuthClient> oauthClientCaptor;

    @Captor
    private ArgumentCaptor<Machine> machineCaptor;

    private AgentRegistrationService agentRegistrationService;
    private AgentRegistrationRequest request;
    private static final String INITIAL_KEY = "test-initial-key";
    private static final String MACHINE_ID = "test-machine-id";
    private static final String CLIENT_SECRET = "01234567890123456789012345678912";
    private static final String ORGANIZATION_ID = "custom-uuid";

    @BeforeEach
    void setUp() {
        agentRegistrationService = new AgentRegistrationService(
                oauthClientRepository,
                machineRepository,
                machineWriter,
                organizationIdResolver,
                agentRegistrationSecretValidator,
                clientSecretValidator,
                agentSecretGenerator,
                passwordEncoder,
                machineIdGenerator,
                agentRegistrationToolInstallationService,
                agentRegistrationProcessor,
                registrationTagAssignmentService,
                installedAgentService,
                toolConnectionService,
                agentRegistrationClientFeatureFlagsService,
                agentRegistrationClientUpdateService,
                agentAudit,
                deletedMachineCleanup,
                registrationTicketService
        );
        lenient().when(agentRegistrationSecretValidator.validate(INITIAL_KEY))
                .thenReturn(new RegistrationCredential.TenantKey("secret-1"));
        request = createTestRequest();
    }

    @Test
    void registerAgent_WithNewMachine_ReturnsCredentials() {
        when(machineIdGenerator.generate()).thenReturn(MACHINE_ID);
        when(oauthClientRepository.existsByMachineId(MACHINE_ID)).thenReturn(false);
        when(agentSecretGenerator.generate()).thenReturn(CLIENT_SECRET);
        when(organizationIdResolver.resolve(any())).thenReturn(ORGANIZATION_ID);
        when(passwordEncoder.encode(CLIENT_SECRET)).thenReturn("encoded-secret");
        when(oauthClientRepository.save(any())).thenAnswer(i -> i.getArguments()[0]);
        when(machineRepository.save(any())).thenAnswer(i -> i.getArguments()[0]);
        auditRunsTheRegistration();

        AgentRegistrationResponse response = agentRegistrationService.register(INITIAL_KEY, request);

        assertNotNull(response);
        assertEquals(MACHINE_ID, response.getMachineId());
        assertEquals("agent_" + MACHINE_ID, response.getClientId());
        assertEquals(CLIENT_SECRET, response.getClientSecret());

        verify(agentRegistrationSecretValidator).validate(INITIAL_KEY);
        verify(machineIdGenerator).generate();
        verify(oauthClientRepository).existsByMachineId(MACHINE_ID);
        verify(agentSecretGenerator).generate();
        verify(passwordEncoder).encode(CLIENT_SECRET);

        verify(oauthClientRepository).save(oauthClientCaptor.capture());
        OAuthClient savedClient = oauthClientCaptor.getValue();
        assertEquals(MACHINE_ID, savedClient.getMachineId());
        assertEquals("agent_" + MACHINE_ID, savedClient.getClientId());
        assertEquals("encoded-secret", savedClient.getClientSecret());
        assertArrayEquals(new String[]{"client_credentials"}, savedClient.getGrantTypes());
        assertArrayEquals(new String[]{"AGENT"}, savedClient.getRoles());

        verify(machineRepository).save(machineCaptor.capture());
        Machine savedMachine = machineCaptor.getValue();
        assertEquals(MACHINE_ID, savedMachine.getMachineId());
        assertEquals("test-hostname", savedMachine.getHostname());
        assertEquals(OsType.WINDOWS, savedMachine.getOsType());
        assertEquals("1.0.0", savedMachine.getAgentVersion());
        assertEquals(ORGANIZATION_ID, savedMachine.getOrganizationId());
        verify(registration).organizationResolved("org-1", ORGANIZATION_ID);
        assertEquals(DeviceStatus.PENDING, savedMachine.getStatus());
        assertNotNull(savedMachine.getPendingSince());
        assertNotNull(savedMachine.getLastSeen());
        assertNotNull(savedMachine.getOrganizationAssignedAt());

        verify(installedAgentService).addInstalledAgent(MACHINE_ID, "openframe-client", "1.0.0", false);
    }

    @Test
    void registerAgent_WithExistingMachine_ThrowsException() {
        when(machineIdGenerator.generate()).thenReturn(MACHINE_ID);
        when(oauthClientRepository.existsByMachineId(MACHINE_ID)).thenReturn(true);
        auditRunsTheRegistration();

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> agentRegistrationService.register(INITIAL_KEY, request)
        );
        assertEquals("Failed to register client", exception.getMessage());

        verify(agentRegistrationSecretValidator).validate(INITIAL_KEY);
        verify(machineIdGenerator).generate();
        verify(oauthClientRepository).existsByMachineId(MACHINE_ID);
        verify(oauthClientRepository, never()).save(any());
        verify(machineRepository, never()).save(any());
        verifyNoInteractions(machineWriter);
    }

    @Test
    void registerAgent_WithTags_AssignsTagsToDevice() {
        when(machineIdGenerator.generate()).thenReturn(MACHINE_ID);
        when(oauthClientRepository.existsByMachineId(MACHINE_ID)).thenReturn(false);
        when(agentSecretGenerator.generate()).thenReturn(CLIENT_SECRET);
        when(organizationIdResolver.resolve(any())).thenReturn(ORGANIZATION_ID);
        when(passwordEncoder.encode(CLIENT_SECRET)).thenReturn("encoded-secret");
        when(oauthClientRepository.save(any())).thenAnswer(i -> i.getArguments()[0]);
        when(machineRepository.save(any())).thenAnswer(i -> i.getArguments()[0]);
        auditRunsTheRegistration();

        List<AgentRegistrationTagInput> tags = List.of(
                AgentRegistrationTagInput.builder().key("site").values(List.of("CHICAGO")).build(),
                AgentRegistrationTagInput.builder().key("environment").values(List.of("production", "staging")).build()
        );
        request.setTags(tags);
        when(registrationTagAssignmentService.assignTags(MACHINE_ID, tags)).thenReturn(List.of("site"));

        AgentRegistrationResponse response = agentRegistrationService.register(INITIAL_KEY, request);

        assertNotNull(response);
        assertEquals(MACHINE_ID, response.getMachineId());

        verify(registrationTagAssignmentService).assignTags(eq(MACHINE_ID), eq(tags));
        verify(registration).tagsAssigned(List.of("site"));
    }

    @Test
    void registerAgent_WithoutTags_DoesNotAssignTags() {
        when(machineIdGenerator.generate()).thenReturn(MACHINE_ID);
        when(oauthClientRepository.existsByMachineId(MACHINE_ID)).thenReturn(false);
        when(agentSecretGenerator.generate()).thenReturn(CLIENT_SECRET);
        when(organizationIdResolver.resolve(any())).thenReturn(ORGANIZATION_ID);
        when(passwordEncoder.encode(CLIENT_SECRET)).thenReturn("encoded-secret");
        when(oauthClientRepository.save(any())).thenAnswer(i -> i.getArguments()[0]);
        when(machineRepository.save(any())).thenAnswer(i -> i.getArguments()[0]);
        auditRunsTheRegistration();

        AgentRegistrationResponse response = agentRegistrationService.register(INITIAL_KEY, request);

        assertNotNull(response);
        verify(registrationTagAssignmentService).assignTags(eq(MACHINE_ID), isNull());
    }

    @Test
    void reinstall_WithValidKeyAndSecret_OverwritesMachineAndReturnsExistingCreds() {
        OAuthClient existingClient = new OAuthClient();
        existingClient.setMachineId(MACHINE_ID);
        existingClient.setClientId("agent_" + MACHINE_ID);
        Machine existingMachine = new Machine();
        existingMachine.setMachineId(MACHINE_ID);
        existingMachine.setHostname("old-host");
        existingMachine.setAgentVersion("0.9.0");
        existingMachine.setOrganizationId("old-org");
        Instant firstRegistration = Instant.now().minusSeconds(3600);
        existingMachine.setRegisteredAt(firstRegistration);
        existingMachine.setStuckNotifiedAt(Instant.now().minusSeconds(1800));
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingClient));
        stubWriterOver(existingMachine);
        when(organizationIdResolver.resolve("org-1")).thenReturn("new-org");
        auditRunsTheReinstall();

        AgentRegistrationResponse response =
                agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        assertNotNull(response);
        assertEquals(MACHINE_ID, response.getMachineId());
        assertEquals("agent_" + MACHINE_ID, response.getClientId());
        assertEquals(CLIENT_SECRET, response.getClientSecret());

        // initial key is validated before the client secret
        InOrder inOrder = inOrder(agentRegistrationSecretValidator, clientSecretValidator);
        inOrder.verify(agentRegistrationSecretValidator).validate(INITIAL_KEY);
        inOrder.verify(clientSecretValidator).validate(existingClient, CLIENT_SECRET, AuditVia.REINSTALL);

        // existing machine row is overwritten with request data (same id), field by field, not recreated or saved whole
        verify(machineRepository, never()).save(any());
        Machine savedMachine = writtenOver(existingMachine);
        assertEquals(MACHINE_ID, savedMachine.getMachineId());
        assertEquals("test-hostname", savedMachine.getHostname());
        assertEquals(OsType.WINDOWS, savedMachine.getOsType());
        assertEquals("1.0.0", savedMachine.getAgentVersion());
        assertEquals("new-org", savedMachine.getOrganizationId()); // organization can change on reinstall
        assertEquals(DeviceStatus.PENDING, savedMachine.getStatus()); // reset to PENDING on reinstall
        assertNotNull(savedMachine.getLastSeen());
        // the stuck-in-PENDING clock restarts and the alert is re-armed; the first registration date stays
        assertNotNull(savedMachine.getPendingSince());
        assertNull(savedMachine.getStuckNotifiedAt());
        assertEquals(firstRegistration, savedMachine.getRegisteredAt());

        verify(organizationIdResolver).resolve("org-1");
        verify(registration).organizationResolved("org-1", "new-org");

        // stale tool connections and installed agents are reset on reinstall
        verify(toolConnectionService).disconnectAll(MACHINE_ID);
        verify(installedAgentService).disconnectAll(MACHINE_ID);

        // setup is re-run
        verify(registrationTagAssignmentService).assignTags(eq(MACHINE_ID), any());
        verify(agentRegistrationToolInstallationService).process(MACHINE_ID);
        verify(agentRegistrationProcessor).postProcessAgentRegistration(machineCaptor.capture(), eq(request));
        assertEquals("new-org", machineCaptor.getValue().getOrganizationId());
        verify(installedAgentService).addInstalledAgent(MACHINE_ID, "openframe-client", "1.0.0", false);

        // nothing is re-created
        verify(machineIdGenerator, never()).generate();
        verify(agentSecretGenerator, never()).generate();
        verify(oauthClientRepository, never()).save(any());
    }

    @Test
    void reinstall_UnderAnotherOrganization_StampsTheNewEnrollment() {
        OAuthClient existingClient = new OAuthClient();
        existingClient.setMachineId(MACHINE_ID);
        Machine existingMachine = new Machine();
        existingMachine.setMachineId(MACHINE_ID);
        existingMachine.setOrganizationId("old-org");
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingClient));
        stubWriterOver(existingMachine);
        when(organizationIdResolver.resolve("org-1")).thenReturn("new-org");
        auditRunsTheReinstall();

        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        Machine savedMachine = writtenOver(existingMachine);
        assertEquals("new-org", savedMachine.getOrganizationId());
        assertNotNull(savedMachine.getOrganizationAssignedAt());
        verify(agentAudit).recordOrganizationChange(machineCaptor.capture(), eq("old-org"));
        assertThat(machineCaptor.getValue())
                .extracting(Machine::getMachineId, Machine::getOrganizationId)
                .containsExactly(MACHINE_ID, "new-org");
    }

    @Test
    void reinstall_UnderTheSameOrganization_KeepsTheEnrollment() {
        Instant assignedAt = Instant.parse("2026-10-20T10:00:00Z");
        OAuthClient existingClient = new OAuthClient();
        existingClient.setMachineId(MACHINE_ID);
        Machine existingMachine = new Machine();
        existingMachine.setMachineId(MACHINE_ID);
        existingMachine.setOrganizationId("same-org");
        existingMachine.setOrganizationAssignedAt(assignedAt);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingClient));
        stubWriterOver(existingMachine);
        when(organizationIdResolver.resolve("org-1")).thenReturn("same-org");
        auditRunsTheReinstall();

        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        Machine savedMachine = writtenOver(existingMachine);
        assertEquals(assignedAt, savedMachine.getOrganizationAssignedAt());
        verify(agentAudit, never()).recordOrganizationChange(any(), any());
    }

    @Test
    void reinstall_wipedDevice_forgetsItsWipeAndLock() {
        // setup
        OAuthClient existingClient = new OAuthClient();
        existingClient.setMachineId(MACHINE_ID);
        Machine wiped = new Machine();
        wiped.setMachineId(MACHINE_ID);
        wiped.setStatus(DeviceStatus.WIPED);
        wiped.setWipe(DeviceWipe.builder().state(DeviceWipeState.WIPED).build());
        wiped.setLock(new DeviceLock());
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingClient));
        stubWriterOver(wiped);
        when(organizationIdResolver.resolve("org-1")).thenReturn("same-org");
        auditRunsTheReinstall();

        // execution
        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        Machine reinstalled = writtenOver(wiped);
        assertThat(reinstalled.getStatus()).isEqualTo(DeviceStatus.PENDING);
        assertThat(reinstalled.getWipe()).isNull();
        assertThat(reinstalled.getLock()).isNull();
    }

    @Test
    void reinstall_failedWipe_keepsItsRecord() {
        // setup
        OAuthClient existingClient = new OAuthClient();
        existingClient.setMachineId(MACHINE_ID);
        DeviceWipe failed = DeviceWipe.builder().state(DeviceWipeState.FAILED).build();
        Machine managed = new Machine();
        managed.setMachineId(MACHINE_ID);
        managed.setWipe(failed);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingClient));
        stubWriterOver(managed);
        when(organizationIdResolver.resolve("org-1")).thenReturn("same-org");
        auditRunsTheReinstall();

        // execution
        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        assertThat(writtenOver(managed).getWipe()).isEqualTo(failed);
    }

    @Test
    void reinstall_FromDeletedStateClearsLegacyMembershipBeforeRestoring() {
        // setup
        OAuthClient existingClient = new OAuthClient();
        existingClient.setMachineId(MACHINE_ID);
        Machine deleted = new Machine();
        deleted.setMachineId(MACHINE_ID);
        deleted.setStatus(DeviceStatus.DELETED);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingClient));
        when(machineRepository.findOnPrimaryByMachineId(MACHINE_ID)).thenReturn(Optional.of(deleted));
        when(organizationIdResolver.resolve("org-1")).thenReturn("same-org");
        when(deletedMachineCleanup.reenrollDeleted(eq(deleted), any())).thenAnswer(invocation ->
                writeResult(deleted, invocation.getArgument(1, MachineUpdate.class)).orElseThrow().after());
        auditRunsTheReinstall();

        // execution
        AgentRegistrationResponse response = agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        assertEquals(MACHINE_ID, response.getMachineId());
        verify(deletedMachineCleanup).reenrollDeleted(eq(deleted), any(MachineUpdate.class));
        verifyNoInteractions(machineWriter);
    }

    @Test
    void reinstall_WithInvalidInitialKey_FailsBeforeClientSecretCheck() {
        doThrow(new AgentRegistrationSecretValidationException(ErrorCode.INITIAL_KEY_INVALID, "Invalid initial key"))
                .when(agentRegistrationSecretValidator).validate(INITIAL_KEY);

        assertThrows(
                AgentRegistrationSecretValidationException.class,
                () -> agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request)
        );

        verify(oauthClientRepository, never()).findByMachineId(any());
        verify(clientSecretValidator, never()).validate(any(), any(), any());
        verify(machineRepository, never()).findOnPrimaryByMachineId(any());
        verify(machineRepository, never()).save(any());
        verifyNoInteractions(machineWriter);
        verify(oauthClientRepository, never()).save(any());
        verify(agentAudit).recordRegistrationRefused(DEVICE_REGISTER_FAIL, MACHINE_ID, "Invalid initial key", request);
    }

    @Test
    void reinstall_WithUnknownMachine_ThrowsGenericInvalidSecret() {
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.empty());

        InvalidClientSecretException ex = assertThrows(
                InvalidClientSecretException.class,
                () -> agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request)
        );
        // indistinguishable from a bad secret: no machine-id existence oracle
        assertEquals(ErrorCode.CLIENT_SECRET_INVALID, ex.getErrorCode());
        assertEquals("Invalid client secret", ex.getMessage());

        verify(clientSecretValidator, never()).validate(any(), any(), any());
        verify(machineRepository, never()).findOnPrimaryByMachineId(any());
        verify(machineRepository, never()).save(any());
        verifyNoInteractions(machineWriter);
        verify(agentAudit).recordRegistrationRefused(DEVICE_AUTH_FAIL, MACHINE_ID, "Unknown machine", request);
    }

    @Test
    void reinstall_WithInvalidClientSecret_ThrowsAndDoesNotTouchMachine() {
        OAuthClient existingClient = new OAuthClient();
        existingClient.setMachineId(MACHINE_ID);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingClient));
        doThrow(new InvalidClientSecretException(ErrorCode.CLIENT_SECRET_INVALID, "Invalid client secret"))
                .when(clientSecretValidator).validate(existingClient, CLIENT_SECRET, AuditVia.REINSTALL);

        assertThrows(
                InvalidClientSecretException.class,
                () -> agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request)
        );

        verify(agentRegistrationSecretValidator).validate(INITIAL_KEY);
        verify(machineRepository, never()).findOnPrimaryByMachineId(any());
        verify(machineRepository, never()).save(any());
        verifyNoInteractions(machineWriter);
        verify(oauthClientRepository, never()).save(any());
    }

    private AgentRegistrationRequest createTestRequest() {
        AgentRegistrationRequest request = new AgentRegistrationRequest();
        request.setHostname("test-hostname");
        request.setOrganizationId("org-1");
        request.setIp("192.168.1.1");
        request.setMacAddress("00:11:22:33:44:55");
        request.setOsUuid("test-os-uuid");
        request.setOsType("WINDOWS");   // agent contract: exact OsType enum name
        request.setAgentVersion("1.0.0");
        return request;
    }

    @Test
    void registerAgent_WithAgentVersion_StoresItsComparableKey() {
        // setup
        stubNewMachineRegistration();
        request.setAgentVersion("1.6.2");

        // execution
        agentRegistrationService.register(INITIAL_KEY, request);

        // verifications
        verify(machineRepository).save(machineCaptor.capture());
        assertThat(machineCaptor.getValue())
                .extracting(Machine::getAgentVersion, Machine::getAgentVersionKey)
                .containsExactly("1.6.2", 1_000_006_000_002L);
    }

    @Test
    void registerAgent_WithUnparseableAgentVersion_StoresNoKey() {
        // setup
        stubNewMachineRegistration();
        request.setAgentVersion("dev-build");

        // execution
        agentRegistrationService.register(INITIAL_KEY, request);

        // verifications
        verify(machineRepository).save(machineCaptor.capture());
        assertThat(machineCaptor.getValue())
                .extracting(Machine::getAgentVersion, Machine::getAgentVersionKey)
                .containsExactly("dev-build", null);
    }

    @Test
    void reinstall_WithNewAgentVersion_OverwritesTheStoredKey() {
        // setup
        Machine existingMachine = new Machine();
        existingMachine.setMachineId(MACHINE_ID);
        existingMachine.setAgentVersion("1.5.9");
        existingMachine.setAgentVersionKey(1_000_005_000_009L);
        stubReinstallOf(existingMachine);
        request.setAgentVersion("1.6.0");

        // execution
        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        assertThat(writtenOver(existingMachine))
                .extracting(Machine::getAgentVersion, Machine::getAgentVersionKey)
                .containsExactly("1.6.0", 1_000_006_000_000L);
    }

    @Test
    void registerAgent_WithHardwareFacts_CopiesThemOntoTheNewMachine() {
        stubNewMachineRegistration();
        request.setSerialNumber("C02XG2JHJG5H");
        request.setManufacturer("Apple Inc.");
        request.setModel("MacBookPro18,3");

        agentRegistrationService.register(INITIAL_KEY, request);

        verify(machineRepository).save(machineCaptor.capture());
        Machine savedMachine = machineCaptor.getValue();
        assertEquals("C02XG2JHJG5H", savedMachine.getSerialNumber());
        assertEquals("Apple Inc.", savedMachine.getManufacturer());
        assertEquals("MacBookPro18,3", savedMachine.getModel());
        assertEquals("test-os-uuid", savedMachine.getOsUuid());
    }

    @Test
    void registerAgent_WithBlankHardwareFacts_LeavesThemUnset() {
        stubNewMachineRegistration();
        request.setSerialNumber("  ");
        request.setManufacturer("");
        request.setModel(null);
        request.setOsUuid(" ");

        agentRegistrationService.register(INITIAL_KEY, request);

        verify(machineRepository).save(machineCaptor.capture());
        Machine savedMachine = machineCaptor.getValue();
        assertNull(savedMachine.getSerialNumber());
        assertNull(savedMachine.getManufacturer());
        assertNull(savedMachine.getModel());
        assertNull(savedMachine.getOsUuid());
    }

    @Test
    void reinstall_WithHardwareFacts_OverwritesTheStoredOnes() {
        stubReinstallOf(machineWithHardwareFacts());
        request.setSerialNumber("NEW-SERIAL");
        request.setManufacturer("Dell Inc.");
        request.setModel("Latitude 7440");
        request.setOsUuid("new-os-uuid");

        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        Machine savedMachine = writtenOver(machineWithHardwareFacts());
        assertEquals("NEW-SERIAL", savedMachine.getSerialNumber());
        assertEquals("Dell Inc.", savedMachine.getManufacturer());
        assertEquals("Latitude 7440", savedMachine.getModel());
        assertEquals("new-os-uuid", savedMachine.getOsUuid());
    }

    @Test
    void reinstall_WithoutHardwareFacts_KeepsTheStoredOnes() {
        stubReinstallOf(machineWithHardwareFacts());
        request.setSerialNumber(" ");
        request.setOsUuid(null);

        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        Machine savedMachine = writtenOver(machineWithHardwareFacts());
        assertEquals("OLD-SERIAL", savedMachine.getSerialNumber());
        assertEquals("LENOVO", savedMachine.getManufacturer());
        assertEquals("ThinkPad T14", savedMachine.getModel());
        assertEquals("old-os-uuid", savedMachine.getOsUuid());
    }

    @Test
    void reinstall_WithUserId_RecordsWhoInstalledTheAgent() {
        stubReinstallOf(machineWithHardwareFacts());
        request.setUserId("new-user");

        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        Machine savedMachine = writtenOver(machineWithHardwareFacts());
        assertEquals("new-user", savedMachine.getUserId());
    }

    @Test
    void reinstall_WithoutUserId_KeepsTheStoredOne() {
        stubReinstallOf(machineWithHardwareFacts());
        request.setUserId(" ");

        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        Machine savedMachine = writtenOver(machineWithHardwareFacts());
        assertEquals("old-user", savedMachine.getUserId());
    }

    @Test
    void registerAgent_WhenPostProcessingFails_MarksTheMachineDeletedAndRethrows() {
        stubNewMachineRegistration();
        IllegalStateException failure = new IllegalStateException("post-processing failed");
        doThrow(failure).when(agentRegistrationProcessor).postProcessAgentRegistration(any(), any());

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> agentRegistrationService.register(INITIAL_KEY, request));

        assertSame(failure, thrown);
        ArgumentCaptor<MachineUpdate> update = ArgumentCaptor.forClass(MachineUpdate.class);
        verify(machineWriter).update(eq(MACHINE_ID), update.capture());
        Machine discarded = new Machine();
        update.getValue().applyTo(discarded);
        assertEquals(DeviceStatus.DELETED, discarded.getStatus());
        verify(installedAgentService).disconnectAll(MACHINE_ID);
    }

    @Test
    void registerAgent_WhenPostProcessingFails_CleansUpTheDiscardedMachine() {
        // setup
        stubNewMachineRegistration();
        doThrow(new IllegalStateException("post-processing failed"))
                .when(agentRegistrationProcessor).postProcessAgentRegistration(any(), any());
        stubFailedRegistrationWriterOver(savedMachineOf("tenant-1"));

        // execution
        assertThrows(IllegalStateException.class, () -> agentRegistrationService.register(INITIAL_KEY, request));

        // verifications
        verify(deletedMachineCleanup).cleanUpDeletedMachine("tenant-1", MACHINE_ID);
    }

    @Test
    void registerAgent_WhenTheDiscardedMachineIsGone_NothingToCleanUp() {
        // setup
        stubNewMachineRegistration();
        doThrow(new IllegalStateException("post-processing failed"))
                .when(agentRegistrationProcessor).postProcessAgentRegistration(any(), any());
        when(machineWriter.update(eq(MACHINE_ID), any(MachineUpdate.class))).thenReturn(Optional.empty());

        // execution
        assertThrows(IllegalStateException.class, () -> agentRegistrationService.register(INITIAL_KEY, request));

        // verifications
        verifyNoInteractions(deletedMachineCleanup);
    }

    @Test
    void registerAgent_WhenTheCleanupFails_StillThrowsTheOriginalError() {
        // setup
        stubNewMachineRegistration();
        IllegalStateException failure = new IllegalStateException("post-processing failed");
        doThrow(failure).when(agentRegistrationProcessor).postProcessAgentRegistration(any(), any());
        stubFailedRegistrationWriterOver(savedMachineOf("tenant-1"));
        doThrow(new IllegalStateException("mongo is down"))
                .when(deletedMachineCleanup).cleanUpDeletedMachine("tenant-1", MACHINE_ID);

        // execution
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> agentRegistrationService.register(INITIAL_KEY, request));

        // verifications
        assertSame(failure, thrown);
    }

    @Test
    void registerAgent_RetryAfterAFailedAttempt_LeavesOneLiveDevice() {
        when(machineIdGenerator.generate()).thenReturn("failed-machine-id", MACHINE_ID);
        when(agentSecretGenerator.generate()).thenReturn(CLIENT_SECRET);
        when(organizationIdResolver.resolve(any())).thenReturn(ORGANIZATION_ID);
        when(machineRepository.save(any())).thenAnswer(i -> i.getArguments()[0]);
        doThrow(new IllegalStateException("installed agent failed"))
                .doNothing()
                .when(installedAgentService).addInstalledAgent(any(), any(), any(), eq(false));
        auditRunsTheRegistration();

        assertThrows(IllegalStateException.class, () -> agentRegistrationService.register(INITIAL_KEY, request));
        AgentRegistrationResponse response = agentRegistrationService.register(INITIAL_KEY, request);

        assertEquals(MACHINE_ID, response.getMachineId());
        ArgumentCaptor<MachineUpdate> update = ArgumentCaptor.forClass(MachineUpdate.class);
        verify(machineWriter).update(eq("failed-machine-id"), update.capture());
        Machine discarded = new Machine();
        update.getValue().applyTo(discarded);
        assertEquals(DeviceStatus.DELETED, discarded.getStatus());
        verify(machineWriter, never()).update(eq(MACHINE_ID), any(MachineUpdate.class));
    }

    @Test
    void registerAgent_WhenTheDiscardItselfFails_StillThrowsTheOriginalError() {
        stubNewMachineRegistration();
        IllegalStateException failure = new IllegalStateException("post-processing failed");
        doThrow(failure).when(agentRegistrationProcessor).postProcessAgentRegistration(any(), any());
        when(machineWriter.update(eq(MACHINE_ID), any(MachineUpdate.class)))
                .thenThrow(new IllegalStateException("mongo is down"));

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> agentRegistrationService.register(INITIAL_KEY, request));

        assertSame(failure, thrown);
    }

    @Test
    void registerAgent_WithOsVersionAndBuild_CopiesThemOntoTheNewMachine() {
        // setup
        stubNewMachineRegistration();
        request.setOsVersion("11.7.10");
        request.setOsBuild("20G1427");

        // execution
        agentRegistrationService.register(INITIAL_KEY, request);

        // verifications
        verify(machineRepository).save(machineCaptor.capture());
        assertThat(machineCaptor.getValue())
                .extracting(Machine::getOsVersion, Machine::getOsBuild)
                .containsExactly("11.7.10", "20G1427");
    }

    @Test
    void registerAgent_WithBlankOsVersionAndBuild_LeavesThemUnset() {
        // setup
        stubNewMachineRegistration();
        request.setOsVersion(" ");
        request.setOsBuild("");

        // execution
        agentRegistrationService.register(INITIAL_KEY, request);

        // verifications
        verify(machineRepository).save(machineCaptor.capture());
        assertThat(machineCaptor.getValue())
                .extracting(Machine::getOsVersion, Machine::getOsBuild)
                .containsExactly(null, null);
    }

    @Test
    void reinstall_WithOsVersionAndBuild_OverwritesTheStoredOnes() {
        // setup
        stubReinstallOf(machineWithOsInfo());
        request.setOsVersion("14.2.1");
        request.setOsBuild("23C71");

        // execution
        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        assertThat(writtenOver(machineWithOsInfo()))
                .extracting(Machine::getOsVersion, Machine::getOsBuild)
                .containsExactly("14.2.1", "23C71");
    }

    @Test
    void reinstall_WithBlankOsVersionAndBuild_KeepsTheStoredOnes() {
        // setup
        stubReinstallOf(machineWithOsInfo());
        request.setOsVersion(" ");
        request.setOsBuild(null);

        // execution
        agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request);

        // verifications
        assertThat(writtenOver(machineWithOsInfo()))
                .extracting(Machine::getOsVersion, Machine::getOsBuild)
                .containsExactly("13.6.1", "22G313");
    }

    private void stubNewMachineRegistration() {
        when(machineIdGenerator.generate()).thenReturn(MACHINE_ID);
        when(oauthClientRepository.existsByMachineId(MACHINE_ID)).thenReturn(false);
        when(agentSecretGenerator.generate()).thenReturn(CLIENT_SECRET);
        when(organizationIdResolver.resolve(any())).thenReturn(ORGANIZATION_ID);
        when(passwordEncoder.encode(CLIENT_SECRET)).thenReturn("encoded-secret");
        when(oauthClientRepository.save(any())).thenAnswer(i -> i.getArguments()[0]);
        when(machineRepository.save(any())).thenAnswer(i -> i.getArguments()[0]);
        auditRunsTheRegistration();
    }

    private void stubReinstallOf(Machine existingMachine) {
        OAuthClient existingClient = new OAuthClient();
        existingClient.setMachineId(MACHINE_ID);
        existingClient.setClientId("agent_" + MACHINE_ID);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingClient));
        stubWriterOver(existingMachine);
        when(organizationIdResolver.resolve("org-1")).thenReturn("new-org");
        auditRunsTheReinstall();
    }

    private void stubWriterOver(Machine existingMachine) {
        when(machineRepository.findOnPrimaryByMachineId(MACHINE_ID)).thenReturn(Optional.of(existingMachine));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenAnswer(invocation ->
                writeResult(existingMachine, invocation.getArgument(2, MachineUpdate.class)));
    }

    private void stubFailedRegistrationWriterOver(Machine existingMachine) {
        when(machineWriter.update(eq(MACHINE_ID), any(MachineUpdate.class))).thenAnswer(invocation ->
                writeResult(existingMachine, invocation.getArgument(1, MachineUpdate.class)));
    }

    private static Optional<MachineWriteResult> writeResult(Machine before, MachineUpdate update) {
        Machine after = copyOf(before);
        update.applyTo(after);
        return Optional.of(new MachineWriteResult(before, after));
    }

    private Machine writtenOver(Machine existingMachine) {
        ArgumentCaptor<MachineUpdate> update = ArgumentCaptor.forClass(MachineUpdate.class);
        verify(machineWriter).update(eq(MACHINE_ID), any(Criteria.class), update.capture());
        assertFalse(update.getValue().paths().stream().anyMatch(path -> path.startsWith("directory")),
                "a reinstall never writes the directory summary");
        Machine after = copyOf(existingMachine);
        update.getValue().applyTo(after);
        return after;
    }

    private static Machine savedMachineOf(String tenantId) {
        Machine machine = new Machine();
        machine.setTenantId(tenantId);
        machine.setMachineId(MACHINE_ID);
        machine.setStatus(DeviceStatus.PENDING);
        return machine;
    }

    private static Machine copyOf(Machine source) {
        Machine copy = new Machine();
        BeanUtils.copyProperties(source, copy);
        return copy;
    }

    private static Machine machineWithHardwareFacts() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setSerialNumber("OLD-SERIAL");
        machine.setManufacturer("LENOVO");
        machine.setModel("ThinkPad T14");
        machine.setOsUuid("old-os-uuid");
        machine.setUserId("old-user");
        return machine;
    }

    @Test
    void register_invalidInitialKey_recordsTheRefusalBeforeAnyMachineExists() {
        doThrow(new AgentRegistrationSecretValidationException(ErrorCode.INITIAL_KEY_INVALID, "Invalid initial key"))
                .when(agentRegistrationSecretValidator).validate(INITIAL_KEY);

        assertThatThrownBy(() -> agentRegistrationService.register(INITIAL_KEY, request))
                .isInstanceOf(AgentRegistrationSecretValidationException.class)
                .hasMessage("Invalid initial key");

        verify(agentAudit).recordRegistrationRefused(DEVICE_REGISTER_FAIL, null, "Invalid initial key", request);
    }

    @Test
    void reinstall_machineGone_refusesWithAConflict() {
        stubRegisteredClient();
        auditRunsTheReinstall();

        assertThatThrownBy(() -> agentRegistrationService.reinstall(INITIAL_KEY, MACHINE_ID, CLIENT_SECRET, request))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Device test-machine-id changed during reinstall. Try again.");
    }

    private void stubRegisteredClient() {
        OAuthClient client = new OAuthClient();
        client.setMachineId(MACHINE_ID);
        when(oauthClientRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(client));
    }

    private void auditRunsTheRegistration() {
        when(agentAudit.register(any(), any(), eq(request), any())).thenAnswer(call ->
                call.<Function<Registration, AgentRegistrationResponse>>getArgument(3).apply(registration));
    }

    private void auditRunsTheReinstall() {
        when(agentAudit.reinstall(eq(MACHINE_ID), any(), any(), eq(request), any())).thenAnswer(call ->
                call.<Function<Registration, AgentRegistrationResponse>>getArgument(4).apply(registration));
    }

    private static Machine machineWithOsInfo() {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setOsVersion("13.6.1");
        machine.setOsBuild("22G313");
        return machine;
    }
}
