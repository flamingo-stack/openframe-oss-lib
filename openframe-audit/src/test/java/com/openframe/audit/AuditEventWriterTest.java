package com.openframe.audit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openframe.audit.targets.AuditTarget;
import com.openframe.audit.targets.AuditTargetRegistry;
import com.openframe.audit.targets.AuditTargetRepository;
import com.openframe.audit.targets.LoadedTarget;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.tenant.SSOPerTenantConfig;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.user.Invitation;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.mapper.AuditEventMapper;
import com.openframe.data.mapper.AuditEventMapper.AuditEventMappingContext;
import com.openframe.data.mapper.AuditEventMapperImpl;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.AuditTenantResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventWriterTest {

    private static final String SUPER_TENANT_ID = "super-tenant";
    private static final String SERVED_TENANT_ID = "tenant-1";
    private static final String USER_ID = "user-1";
    private static final String MACHINE_ID = "machine-1";
    private static final Instant NOW = Instant.parse("2026-12-13T10:01:00Z");
    private static final AuditRequestInfo REQUEST_INFO =
            new AuditRequestInfo("203.0.113.5", "Mingo", "request-7", "session-7");
    private static final AuditContext JOB_CONTEXT =
            new AuditContext(AuditActor.system("script-watchdog"), REQUEST_INFO, null);
    private static final AuditTarget<Ticket> TICKET_TARGET =
            AuditTarget.of(AuditTargetType.TICKET, Ticket.class, Ticket::getTitle)
                    .withOrganizationId(Ticket::getOrganizationId)
                    .withDeviceId(Ticket::getDeviceId);
    private static final AuditTarget<Machine> DEVICE_TARGET =
            AuditTarget.of(AuditTargetType.DEVICE, Machine.class, Machine::deviceName)
                    .withOrganizationId(Machine::getOrganizationId)
                    .withDeviceId(Machine::getMachineId);
    private static final AuditTarget<Organization> ORGANIZATION_TARGET =
            AuditTarget.of(AuditTargetType.ORGANIZATION, Organization.class, Organization::getName)
                    .withOrganizationId(Organization::getOrganizationId);

    @Mock private AuditKafkaProducer producer;
    @Mock private UserRepository userRepository;
    @Mock private AuditTargetRepository targetRepository;
    @Mock private AuditTenantResolver tenantResolver;
    @Spy private AuditEventMapper auditEventMapper = new AuditEventMapperImpl();
    @Mock private AuditClock auditClock;
    @Captor private ArgumentCaptor<AuditEvent> eventsCaptor;
    @Captor private ArgumentCaptor<AuditEntry> entryCaptor;

    private final Logger logger = (Logger) LoggerFactory.getLogger(AuditEventWriter.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private AuditEventWriter writer;

    @BeforeEach
    void setUp() {
        writer = writer(new AuditTargetRegistry(List.of()));
        lenient().when(tenantResolver.superTenantId()).thenReturn(SUPER_TENANT_ID);
        lenient().when(tenantResolver.belongsToTenant(any(), any())).thenReturn(true);
        lenient().when(auditClock.now()).thenReturn(NOW);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
    }

    @Test
    void write_severalEntries_readsTheActorsNameOnce() {
        when(userRepository.findById("staff-1")).thenReturn(Optional.of(user("John", null)));

        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE), entry(AuditAction.TICKET_ARCHIVE)),
                contextOf(AuditActor.staff("staff-1")), true);

        assertThat(savedEvents()).extracting(AuditEvent::getActorName).containsExactly("John", "John");
        verify(userRepository).findById("staff-1");
    }

    @Test
    void write_firstEventNotStored_sendsTheSecondAndReturnsFalse() {
        // setup
        AuditEvent first = AuditEvent.builder().id("event-1").build();
        AuditEvent second = AuditEvent.builder().id("event-2").build();
        doReturn(first, second).when(auditEventMapper)
                .toEvent(any(AuditEntry.class), any(AuditActor.class), any(AuditEventMappingContext.class));
        when(producer.send(first)).thenReturn(false);

        // execution
        boolean stored = writer.write(
                List.of(entry(AuditAction.TICKET_ARCHIVE), entry(AuditAction.TICKET_ARCHIVE)), JOB_CONTEXT, true);

        // verifications
        assertThat(stored).isFalse();
        verify(producer).send(second);
    }

    @ParameterizedTest
    @MethodSource("people")
    void write_personActor_storesTheUsersName(AuditActor person) {
        when(userRepository.findById(person.id())).thenReturn(Optional.of(user("Anna", "Kowalski")));

        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), contextOf(person), true);

        assertThat(savedEvents()).extracting(AuditEvent::getActorName).containsExactly("Anna Kowalski");
    }

    @Test
    void write_tokenHoldsNoRole_storesTheRoleOfTheUserRecord() {
        // setup
        userRecordHoldsTheTechnicianRole();

        // execution
        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), contextOf(AuditActor.user(USER_ID)), true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getActorRoles).containsExactly(List.of("TECHNICIAN"));
    }

    @Test
    void write_userRecordHoldsAnotherRole_storesTheTokensRole() {
        // setup
        userRecordHoldsTheTechnicianRole();

        // execution
        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), contextOf(admin()), true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getActorRoles).containsExactly(List.of("ADMIN"));
    }

    @Test
    void write_staffActsInACustomersTenant_storesTheNameFromOpenFramesOwnTenant() {
        // setup
        when(userRepository.findByTenantIdAndId(SUPER_TENANT_ID, "staff-1"))
                .thenReturn(Optional.of(user("John", "Smith")));

        // execution
        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), contextOf(AuditActor.staff("staff-1")), true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getActorName).containsExactly("John Smith");
    }

    @Test
    void write_personKnownOnlyByIdIsOfOpenFramesOwnTenant_storesThemAsStaff() {
        // setup
        User colleague = user("John", "Smith");
        colleague.setTenantId(SUPER_TENANT_ID);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(colleague));

        // execution
        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), contextOf(AuditActor.user(USER_ID)), true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getActorType).containsExactly(AuditActorType.STAFF);
    }

    @Test
    void write_personKnownOnlyByIdIsOfACustomersTenant_storesThemAsUserWithTheEmailOfTheRecord() {
        // setup
        User technician = user("Anna", "Kowalski");
        technician.setTenantId(SERVED_TENANT_ID);
        technician.setEmail("anna@acme.com");
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(technician));

        // execution
        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), contextOf(AuditActor.user(USER_ID)), true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getActorType, AuditEvent::getActorEmail)
                .containsExactly(tuple(AuditActorType.USER, "anna@acme.com"));
    }

    @Test
    void write_accountDeletedByItsOwner_storesNoEmail() {
        // setup
        User deleted = user("Deleted", "User");
        deleted.setEmail("deleted-user-1@deleted.invalid");
        deleted.setStatus(UserStatus.SELF_DELETED);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(deleted));

        // execution
        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), contextOf(admin()), true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getActorEmail).containsOnlyNulls();
    }

    @Test
    void write_deviceActorAndEntryWithoutADevice_filesTheEventUnderThatDeviceAndItsCustomer() {
        // setup
        when(targetRepository.load(List.of(DEVICE_TARGET), MACHINE_ID))
                .thenReturn(Optional.of(device(MACHINE_ID, "LAPTOP-7F3A", "org-9")));

        // execution
        writer(targetsOf(DEVICE_TARGET)).write(List.of(entry(AuditAction.TICKET_ARCHIVE)), deviceContext(), true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getDeviceId, AuditEvent::getOrganizationId)
                .containsExactly(tuple(MACHINE_ID, "org-9"));
    }

    @Test
    void write_deviceActorAndEntryOfAnotherDevice_keepsTheDeviceOfTheEntry() {
        writer.write(List.of(scriptRunOn("machine-2")), deviceContext(), false);

        assertThat(mappedEntry().getDeviceId()).isEqualTo("machine-2");
    }

    @Test
    void write_deviceActor_storesTheNameOfItsMachine() {
        when(targetRepository.load(List.of(DEVICE_TARGET), MACHINE_ID)).thenReturn(storedDevice());

        writer(targetsOf(DEVICE_TARGET)).write(List.of(entry(AuditAction.DEVICE_REGISTER)), deviceContext(), true);

        assertThat(savedEvents()).extracting(AuditEvent::getActorName).containsExactly("LAPTOP-7F3A");
    }

    @Test
    void write_deviceActsOnItself_readsTheDeviceOnce() {
        // setup
        when(targetRepository.load(List.of(DEVICE_TARGET), MACHINE_ID)).thenReturn(storedDevice());
        AuditEntry entry = entry(AuditAction.DEVICE_REGISTER).toBuilder().targetId(MACHINE_ID).build();

        // execution
        writer(targetsOf(DEVICE_TARGET)).write(List.of(entry), deviceContext(), true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getActorName, AuditEvent::getTargetName)
                .containsExactly(tuple("LAPTOP-7F3A", "LAPTOP-7F3A"));
        verify(targetRepository).load(List.of(DEVICE_TARGET), MACHINE_ID);
    }

    @Test
    void write_actorWithItsOwnName_storesItWithoutARead() {
        // setup
        AuditEntry entry = entry(AuditAction.TICKET_ARCHIVE);

        // execution
        writer.write(List.of(entry), JOB_CONTEXT, true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getActorName).containsExactly("script-watchdog");
        verifyNoInteractions(userRepository, targetRepository);
    }

    @Test
    void write_entryWithoutOccurredAt_usesTheAuditClock() {
        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), JOB_CONTEXT, true);

        assertThat(savedEvents()).extracting(AuditEvent::getOccurredAt).containsExactly(NOW);
    }

    @Test
    void write_entryWithOccurredAt_keepsIt() {
        // setup
        Instant occurredAt = NOW.minusSeconds(90);
        AuditEntry entry = entry(AuditAction.TICKET_ARCHIVE).toBuilder().occurredAt(occurredAt).build();

        // execution
        writer.write(List.of(entry), JOB_CONTEXT, true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getOccurredAt).containsExactly(occurredAt);
    }

    @Test
    void write_apiKeyWithoutName_readsNoName() {
        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)),
                contextOf(AuditActor.unknownApiKey("key-9", null)), true);

        assertThat(savedEvents()).extracting(AuditEvent::getActorName).containsOnlyNulls();
        verifyNoInteractions(userRepository, targetRepository);
    }

    @Test
    void write_actorNameReadFails_storesTheEventWithoutTheName() {
        when(userRepository.findById("staff-1")).thenThrow(new DataAccessResourceFailureException("mongo down"));

        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), contextOf(AuditActor.staff("staff-1")), true);

        assertThat(savedEvents()).extracting(AuditEvent::getActorName).containsOnlyNulls();
        assertLoggedDataAccessError("Audit lookup of the user failed, the event is stored without it");
    }

    @Test
    void write_mingoActor_storesTheNameOfTheUserItActsFor() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user("Anna", "Kowalski")));

        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), contextOf(AuditActor.mingo(USER_ID)), true);

        assertThat(savedEvents()).extracting(AuditEvent::getOnBehalfOfName).containsExactly("Anna Kowalski");
    }

    @Test
    void write_faeActor_storesTheNameOfTheDeviceItActsFor() {
        when(targetRepository.load(List.of(DEVICE_TARGET), MACHINE_ID)).thenReturn(storedDevice());

        writer(targetsOf(DEVICE_TARGET))
                .write(List.of(entry(AuditAction.TICKET_ARCHIVE)), contextOf(AuditActor.fae(MACHINE_ID)), true);

        assertThat(savedEvents()).extracting(AuditEvent::getOnBehalfOfName).containsExactly("LAPTOP-7F3A");
    }

    @Test
    void write_actorWithApprover_storesTheApproversName() {
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user("Anna", "Kowalski")));
        when(userRepository.findById("user-2")).thenReturn(Optional.of(user("Ola", "Nowak")));
        AuditActor approver =
                AuditActor.fromUser("user-2", "ola@acme.com", List.of("ADMIN"), SERVED_TENANT_ID, SUPER_TENANT_ID);

        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)),
                contextOf(AuditActor.mingo(USER_ID).withApprover(approver)), true);

        assertThat(savedEvents()).extracting(AuditEvent::getApproverName).containsExactly("Ola Nowak");
    }

    @Test
    void write_targetFieldsMissing_takesThemFromTheStoredTarget() {
        when(targetRepository.load(List.of(TICKET_TARGET), "ticket-1")).thenReturn(storedTicket());

        writer(targetsOf(TICKET_TARGET)).write(List.of(ticketArchive()), JOB_CONTEXT, true);

        assertThat(mappedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly("Printer offline", "org-7", "device-7");
    }

    @Test
    void write_severalEntriesOfOneTarget_readsItOnce() {
        // setup
        when(targetRepository.load(List.of(TICKET_TARGET), "ticket-1")).thenReturn(storedTicket());

        // execution
        writer(targetsOf(TICKET_TARGET)).write(List.of(ticketArchive(), ticketArchive()), JOB_CONTEXT, true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getTargetName)
                .containsExactly("Printer offline", "Printer offline");
        verify(targetRepository).load(List.of(TICKET_TARGET), "ticket-1");
    }

    @Test
    void write_targetNameAndCustomerGiven_keepsThemOverTheStoredOnes() {
        when(targetRepository.load(List.of(TICKET_TARGET), "ticket-1")).thenReturn(storedTicket());

        writer(targetsOf(TICKET_TARGET)).write(List.of(ticketArchive().toBuilder()
                .targetName("Printer offline at the time")
                .organizationId("org-1")
                .build()), JOB_CONTEXT, true);

        assertThat(mappedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly("Printer offline at the time", "org-1", "device-7");
    }

    @Test
    void write_targetNameCustomerAndDeviceGiven_readsNoTarget() {
        writer(targetsOf(TICKET_TARGET)).write(List.of(ticketArchive().toBuilder()
                .targetName("Printer offline")
                .organizationId("org-1")
                .deviceId("device-1")
                .build()), JOB_CONTEXT, true);

        assertThat(mappedEntry().getTargetName()).isEqualTo("Printer offline");
        verify(targetRepository, never()).load(List.of(TICKET_TARGET), "ticket-1");
    }

    @Test
    void write_deviceWithoutCustomer_takesTheCustomerOfTheDevice() {
        AuditTarget<Machine> deviceTarget = AuditTarget.of(AuditTargetType.DEVICE, Machine.class, Machine::deviceName)
                .withOrganizationId(Machine::getOrganizationId);
        Machine device = new Machine();
        device.setOrganizationId("org-9");
        when(targetRepository.load(List.of(deviceTarget), MACHINE_ID))
                .thenReturn(Optional.of(new LoadedTarget(deviceTarget, device, null)));

        writer(targetsOf(deviceTarget)).write(List.of(entry(AuditAction.SCRIPT_RUN).toBuilder()
                .targetId("script-1")
                .deviceId(MACHINE_ID)
                .build()), JOB_CONTEXT, false);

        assertThat(mappedEntry().getOrganizationId()).isEqualTo("org-9");
    }

    @Test
    void write_targetGivesADeviceButNoCustomer_takesTheCustomerOfThatDevice() {
        Optional<LoadedTarget> ticketWithoutCustomer = storedTicket();
        ((Ticket) ticketWithoutCustomer.orElseThrow().document()).setOrganizationId(null);
        Machine device = new Machine();
        device.setOrganizationId("org-9");
        when(targetRepository.load(List.of(TICKET_TARGET), "ticket-1")).thenReturn(ticketWithoutCustomer);
        when(targetRepository.load(List.of(DEVICE_TARGET), "device-7"))
                .thenReturn(Optional.of(new LoadedTarget(DEVICE_TARGET, device, null)));

        writer(new AuditTargetRegistry(List.of(() -> List.of(TICKET_TARGET, DEVICE_TARGET))))
                .write(List.of(ticketArchive()), JOB_CONTEXT, true);

        assertThat(mappedEntry())
                .extracting(AuditEntry::getDeviceId, AuditEntry::getOrganizationId)
                .containsExactly("device-7", "org-9");
    }

    @Test
    void write_deviceWithItsCustomerGiven_keepsTheGivenCustomer() {
        // setup
        Machine device = machine();
        device.setOrganizationId("org-9");
        String organizationId = "org-1";
        String organizationName = "Acme";
        Organization organization = Organization.builder().name(organizationName).build();
        when(targetRepository.load(List.of(DEVICE_TARGET), MACHINE_ID))
                .thenReturn(Optional.of(new LoadedTarget(DEVICE_TARGET, device, null)));
        when(targetRepository.load(List.of(ORGANIZATION_TARGET), organizationId))
                .thenReturn(Optional.of(new LoadedTarget(ORGANIZATION_TARGET, organization, null)));

        AuditEventWriter writer = writer(new AuditTargetRegistry(List.of(() -> List.of(DEVICE_TARGET, ORGANIZATION_TARGET))));
        AuditEntry entry = scriptRunOnTheDevice().toBuilder().organizationId(organizationId).build();

        // execution
        writer.write(List.of(entry), JOB_CONTEXT, false);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getOrganizationId, AuditEvent::getOrganizationName)
                .containsExactly(tuple(organizationId, organizationName));
    }

    @Test
    void write_deviceIsTheTarget_readsTheDeviceOnceForItsName() {
        when(targetRepository.load(List.of(DEVICE_TARGET), MACHINE_ID))
                .thenReturn(storedDevice());

        writer(targetsOf(DEVICE_TARGET)).write(List.of(entry(AuditAction.DEVICE_REGISTER).toBuilder()
                .targetId(MACHINE_ID)
                .deviceId(MACHINE_ID)
                .build()), JOB_CONTEXT, false);

        assertThat(savedEvents()).extracting(AuditEvent::getDeviceName).containsExactly("LAPTOP-7F3A");
        verify(targetRepository).load(List.of(DEVICE_TARGET), MACHINE_ID);
    }

    @Test
    void write_customerIsTheNamedTarget_storesThatNameWithoutARead() {
        // setup
        AuditEntry entry = entry(AuditAction.ORGANIZATION_CREATE).toBuilder()
                .targetId("org-1")
                .targetName("Acme")
                .organizationId("org-1")
                .build();

        // execution
        writer.write(List.of(entry), JOB_CONTEXT, false);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getOrganizationName).containsExactly("Acme");
        verifyNoInteractions(targetRepository);
    }

    @Test
    void write_eventOfNoCustomerDeviceOrPersonBehindIt_storesNoNamesForThem() {
        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), JOB_CONTEXT, false);

        assertThat(savedEvents()).singleElement()
                .returns(null, AuditEvent::getOrganizationName)
                .returns(null, AuditEvent::getDeviceName)
                .returns(null, AuditEvent::getOnBehalfOfName);
    }

    @Test
    void write_eventsOfSeveralDevices_readsAllDevicesAndAllCustomersInOneCallEach() {
        // setup
        Map<String, LoadedTarget> devices = Map.of(
                "machine-1", device("machine-1", "LAPTOP-7F3A", "org-1"),
                "machine-2", device("machine-2", "SRV-DB", "org-2"));
        Map<String, LoadedTarget> customers = Map.of(
                "org-1", customer("org-1", "Acme"),
                "org-2", customer("org-2", "Globex"));
        when(targetRepository.loadAll(AuditTargetType.DEVICE, Set.of("machine-1", "machine-2"))).thenReturn(devices);
        when(targetRepository.loadAll(AuditTargetType.ORGANIZATION, Set.of("org-1", "org-2"))).thenReturn(customers);

        // execution
        writer.write(List.of(scriptRunOn("machine-1"), scriptRunOn("machine-2")), JOB_CONTEXT, false);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getDeviceName, AuditEvent::getOrganizationName)
                .containsExactly(tuple("LAPTOP-7F3A", "Acme"), tuple("SRV-DB", "Globex"));
        verify(targetRepository, never()).load(any(), any());
    }

    @Test
    void write_eventsOfSeveralTickets_readsAllTicketsAndAllTheirDevicesInOneCallEach() {
        // setup
        when(targetRepository.loadAll(AuditTargetType.TICKET, Set.of("ticket-1", "ticket-2"))).thenReturn(Map.of(
                "ticket-1", ticket("Printer offline", "machine-1"),
                "ticket-2", ticket("No sound", "machine-2")));
        when(targetRepository.loadAll(AuditTargetType.DEVICE, Set.of("machine-1", "machine-2"))).thenReturn(Map.of(
                "machine-1", device("machine-1", "LAPTOP-7F3A", null),
                "machine-2", device("machine-2", "SRV-DB", null)));
        AuditEntry secondArchive = ticketArchive().toBuilder().targetId("ticket-2").build();

        // execution
        writer.write(List.of(ticketArchive(), secondArchive), JOB_CONTEXT, true);

        // verifications
        assertThat(savedEvents()).extracting(AuditEvent::getTargetName, AuditEvent::getDeviceName)
                .containsExactly(tuple("Printer offline", "LAPTOP-7F3A"), tuple("No sound", "SRV-DB"));
        verify(targetRepository, never()).load(any(), any());
    }

    @Test
    void write_deviceNotFound_storesTheEventWithoutACustomer() {
        when(targetRepository.load(List.of(DEVICE_TARGET), MACHINE_ID)).thenReturn(Optional.empty());

        writer(targetsOf(DEVICE_TARGET)).write(List.of(scriptRunOnTheDevice()), JOB_CONTEXT, false);

        assertThat(mappedEntry()).extracting(AuditEntry::getDeviceId, AuditEntry::getOrganizationId)
                .containsExactly(MACHINE_ID, null);
    }

    @Test
    void write_deviceReadFails_storesTheEventWithoutACustomer() {
        // setup
        when(producer.send(any(AuditEvent.class))).thenReturn(true);
        when(targetRepository.load(List.of(DEVICE_TARGET), MACHINE_ID))
                .thenThrow(new DataAccessResourceFailureException("mongo down"));

        // execution
        boolean stored = writer(targetsOf(DEVICE_TARGET)).write(List.of(scriptRunOnTheDevice()), JOB_CONTEXT, false);

        // verifications
        assertThat(stored).isTrue();
        assertThat(savedEvents()).extracting(AuditEvent::getDeviceId, AuditEvent::getOrganizationId)
                .containsExactly(tuple(MACHINE_ID, null));
    }

    @Test
    void write_targetReadFails_passesTheEntryOnWithoutItsName() {
        when(targetRepository.load(List.of(TICKET_TARGET), "ticket-1"))
                .thenThrow(new DataAccessResourceFailureException("mongo down"));

        writer(targetsOf(TICKET_TARGET)).write(List.of(ticketArchive()), JOB_CONTEXT, true);

        assertThat(mappedEntry()).extracting(AuditEntry::getTargetId, AuditEntry::getTargetName)
                .containsExactly("ticket-1", null);
        assertLoggedDataAccessError("Audit lookup of the target of ticket.archive failed, the event is stored without it");
    }

    @Test
    void write_targetWithoutIdNotKeyedByTenant_passesItOnWithoutIdAndReadsNothing() {
        writer(targetsOf(TICKET_TARGET)).write(List.of(entry(AuditAction.TICKET_ARCHIVE)), JOB_CONTEXT, true);

        assertThat(mappedEntry().getTargetId()).isNull();
        verify(tenantResolver, never()).isolatedTenantId();
        verifyNoInteractions(targetRepository);
    }

    @Test
    void write_targetKeyedByTenantWithoutId_readsItByTheServedTenant() {
        AuditTarget<SSOPerTenantConfig> ssoTarget = AuditTarget.of(AuditTargetType.SSO_CONFIG,
                SSOPerTenantConfig.class, SSOPerTenantConfig::getProvider).withIdField(AuditTarget.TENANT_ID_FIELD);
        SSOPerTenantConfig config = new SSOPerTenantConfig();
        config.setProvider("google");
        when(tenantResolver.isolatedTenantId()).thenReturn(SERVED_TENANT_ID);
        when(targetRepository.load(List.of(ssoTarget), SERVED_TENANT_ID))
                .thenReturn(Optional.of(new LoadedTarget(ssoTarget, config, null)));

        writer(targetsOf(ssoTarget)).write(List.of(entry(AuditAction.SSO_CONFIG_TOGGLE)), JOB_CONTEXT, true);

        assertThat(mappedEntry()).extracting(AuditEntry::getTargetId, AuditEntry::getTargetName)
                .containsExactly(SERVED_TENANT_ID, "google");
    }

    @Test
    void write_secretTargetId_readsTheRecordByThePlainIdAndPassesOnItsHash() {
        AuditTarget<Invitation> invitations = invitationTarget();
        Invitation invitation = new Invitation();
        invitation.setEmail("new@acme.com");
        when(targetRepository.load(List.of(invitations), "abc"))
                .thenReturn(Optional.of(new LoadedTarget(invitations, invitation, null)));

        writer(targetsOf(invitations)).write(
                List.of(entry(AuditAction.INVITATION_REVOKE).toBuilder().targetId("abc").build()), JOB_CONTEXT, true);

        assertThat(mappedEntry()).extracting(AuditEntry::getTargetId, AuditEntry::getTargetName)
                .containsExactly("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "new@acme.com");
    }

    @Test
    void write_loadTargetOff_passesTheEntryOnUnread() {
        writer(targetsOf(TICKET_TARGET)).write(List.of(ticketArchive()), JOB_CONTEXT, false);

        assertThat(mappedEntry().getTargetId()).isEqualTo("ticket-1");
        verifyNoInteractions(targetRepository);
    }

    @Test
    void write_targetRecordOfAnotherTenant_passesTheEntryOnWithoutItsNameCustomerDeviceAndChanges() {
        when(tenantResolver.tenantFor(any(), any())).thenReturn("tenant-a");
        when(tenantResolver.belongsToTenant("tenant-b", "tenant-a")).thenReturn(false);

        writer.write(List.of(namedTicketArchiveOf("tenant-b")), JOB_CONTEXT, false);

        assertThat(mappedEntry())
                .extracting(AuditEntry::getTargetId, AuditEntry::getTargetName, AuditEntry::getOrganizationId,
                        AuditEntry::getDeviceId, AuditEntry::getChanges, AuditEntry::getDetails)
                .containsExactly("ticket-1", null, null, null, null, Map.of("via", "dialog"));
    }

    @Test
    void write_targetRecordOfTheEventsTenant_passesTheEntryOnWhole() {
        when(tenantResolver.tenantFor(any(), any())).thenReturn("tenant-a");
        when(tenantResolver.belongsToTenant("tenant-a", "tenant-a")).thenReturn(true);
        AuditEntry entry = namedTicketArchiveOf("tenant-a");

        writer.write(List.of(entry), JOB_CONTEXT, false);

        assertThat(mappedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId,
                        AuditEntry::getChanges)
                .containsExactly("Printer offline", "org-7", "device-7", entry.getChanges());
    }

    @Test
    void write_targetReadFromARecordOfAnotherTenant_passesTheEntryOnWithoutThatRecordsFields() {
        when(tenantResolver.tenantFor(any(), any())).thenReturn("tenant-a");
        when(tenantResolver.belongsToTenant("tenant-b", "tenant-a")).thenReturn(false);
        Optional<LoadedTarget> foreignTicket = storedTicket();
        ((Ticket) foreignTicket.orElseThrow().document()).setTenantId("tenant-b");
        when(targetRepository.load(List.of(TICKET_TARGET), "ticket-1")).thenReturn(foreignTicket);

        writer(targetsOf(TICKET_TARGET)).write(List.of(ticketArchive()), JOB_CONTEXT, true);

        assertThat(mappedEntry())
                .extracting(AuditEntry::getTargetName, AuditEntry::getOrganizationId, AuditEntry::getDeviceId)
                .containsExactly(null, null, null);
    }

    @Test
    void stopTrackingChildrenOf_eventStoredUnderATrackedAction_isTrue() {
        when(producer.send(any(AuditEvent.class))).thenReturn(true);
        writer.trackChildrenOf("event-1");

        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), JOB_CONTEXT.withParent("event-1"), true);

        assertThat(writer.stopTrackingChildrenOf("event-1")).isTrue();
    }

    @Test
    void stopTrackingChildrenOf_eventUnderATrackedActionNotStored_isFalse() {
        when(producer.send(any(AuditEvent.class))).thenReturn(false);
        writer.trackChildrenOf("event-1");

        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), JOB_CONTEXT.withParent("event-1"), true);

        assertThat(writer.stopTrackingChildrenOf("event-1")).isFalse();
    }

    @Test
    void stopTrackingChildrenOf_noEventStoredUnderTheTrackedAction_isFalse() {
        when(producer.send(any(AuditEvent.class))).thenReturn(true);
        writer.trackChildrenOf("event-1");

        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), JOB_CONTEXT, true);

        assertThat(writer.stopTrackingChildrenOf("event-1")).isFalse();
    }

    @Test
    void stopTrackingChildrenOf_eventStoredUnderAnActionThatIsNotTracked_isFalse() {
        when(producer.send(any(AuditEvent.class))).thenReturn(true);

        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), JOB_CONTEXT.withParent("event-1"), true);

        assertThat(writer.stopTrackingChildrenOf("event-1")).isFalse();
    }

    @Test
    void stopTrackingChildrenOf_askedASecondTime_isFalse() {
        when(producer.send(any(AuditEvent.class))).thenReturn(true);
        writer.trackChildrenOf("event-1");
        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), JOB_CONTEXT.withParent("event-1"), true);
        writer.stopTrackingChildrenOf("event-1");

        assertThat(writer.stopTrackingChildrenOf("event-1")).isFalse();
    }

    @Test
    void hasChildren_eventStoredUnderTheTrackedAction_isTrue() {
        when(producer.send(any(AuditEvent.class))).thenReturn(true);
        writer.trackChildrenOf("event-1");

        writer.write(List.of(entry(AuditAction.TICKET_ARCHIVE)), JOB_CONTEXT.withParent("event-1"), true);

        assertThat(writer.hasChildren("event-1")).isTrue();
    }

    @Test
    void hasChildren_noEventStoredUnderTheTrackedAction_isFalse() {
        writer.trackChildrenOf("event-1");

        assertThat(writer.hasChildren("event-1")).isFalse();
    }

    @Test
    void hasChildren_actionNotTracked_isFalse() {
        assertThat(writer.hasChildren("event-1")).isFalse();
    }

    @Test
    void targetIdOf_tenantWithoutId_isTheServedTenant() {
        when(tenantResolver.isolatedTenantId()).thenReturn(SERVED_TENANT_ID);

        assertThat(writer.targetIdOf(AuditTargetType.TENANT, null)).isEqualTo(SERVED_TENANT_ID);
    }

    static Stream<AuditActor> people() {
        return Stream.of(admin(), AuditActor.staff("staff-1"));
    }

    private static AuditActor admin() {
        return AuditActor.fromUser(USER_ID, "anna@acme.com", List.of("ADMIN"), SERVED_TENANT_ID, SUPER_TENANT_ID);
    }

    private void userRecordHoldsTheTechnicianRole() {
        User technician = user("Anna", "Kowalski");
        technician.setAccess(AccessAssignment.builder().roleId("TECHNICIAN").build());
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(technician));
    }

    private AuditEventWriter writer(AuditTargetRegistry targets) {
        return new AuditEventWriter(producer, userRepository, targetRepository, tenantResolver, targets,
                auditEventMapper, auditClock);
    }

    private static AuditEntry scriptRunOn(String machineId) {
        return entry(AuditAction.SCRIPT_RUN).toBuilder().deviceId(machineId).build();
    }

    private static LoadedTarget device(String machineId, String hostname, String organizationId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setHostname(hostname);
        machine.setOrganizationId(organizationId);
        return new LoadedTarget(DEVICE_TARGET, machine, null);
    }

    private static LoadedTarget customer(String organizationId, String name) {
        Organization organization = Organization.builder().organizationId(organizationId).name(name).build();
        return new LoadedTarget(ORGANIZATION_TARGET, organization, null);
    }

    private static AuditTargetRegistry targetsOf(AuditTarget<?> target) {
        return new AuditTargetRegistry(List.of(() -> List.of(target)));
    }

    private static AuditTarget<Invitation> invitationTarget() {
        return AuditTarget.of(AuditTargetType.INVITATION, Invitation.class, Invitation::getEmail).withSecretId(true);
    }

    private void assertLoggedDataAccessError(String message) {
        assertThat(appender.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage,
                        logged -> logged.getThrowableProxy().getClassName())
                .containsExactly(tuple(Level.ERROR, message, DataAccessResourceFailureException.class.getName()));
    }

    private AuditEntry mappedEntry() {
        verify(auditEventMapper).toEvent(entryCaptor.capture(), any(AuditActor.class), any(AuditEventMappingContext.class));
        return entryCaptor.getValue();
    }

    private List<AuditEvent> savedEvents() {
        verify(producer, atLeastOnce()).send(eventsCaptor.capture());
        return eventsCaptor.getAllValues();
    }

    private static AuditContext contextOf(AuditActor actor) {
        return new AuditContext(actor, REQUEST_INFO, null);
    }

    private static AuditContext deviceContext() {
        return contextOf(AuditActor.fromAgent(MACHINE_ID, List.of("AGENT"), SERVED_TENANT_ID));
    }

    private static AuditEntry entry(AuditAction action) {
        return AuditEntry.builder().action(action).outcome(AuditOutcome.SUCCESS).build();
    }

    private static AuditEntry namedTicketArchiveOf(String targetTenantId) {
        return ticketArchive().toBuilder()
                .targetName("Printer offline")
                .organizationId("org-7")
                .deviceId("device-7")
                .targetTenantId(targetTenantId)
                .details(Map.of("via", "dialog"))
                .changes(Map.of("statusKind", new AuditChange("OPEN", "ARCHIVED")))
                .build();
    }

    private static AuditEntry ticketArchive() {
        return entry(AuditAction.TICKET_ARCHIVE).toBuilder().targetId("ticket-1").build();
    }

    private static AuditEntry scriptRunOnTheDevice() {
        return entry(AuditAction.SCRIPT_RUN).toBuilder().targetId("script-1").deviceId(MACHINE_ID).build();
    }

    private static Optional<LoadedTarget> storedTicket() {
        Ticket ticket = new Ticket();
        ticket.setTitle("Printer offline");
        ticket.setOrganizationId("org-7");
        ticket.setDeviceId("device-7");
        return Optional.of(new LoadedTarget(TICKET_TARGET, ticket, null));
    }

    private static LoadedTarget ticket(String title, String deviceId) {
        Ticket ticket = new Ticket();
        ticket.setTitle(title);
        ticket.setDeviceId(deviceId);
        return new LoadedTarget(TICKET_TARGET, ticket, null);
    }

    private static Optional<LoadedTarget> storedDevice() {
        return Optional.of(new LoadedTarget(DEVICE_TARGET, machine(), null));
    }

    private static User user(String firstName, String lastName) {
        User user = new User();
        user.setFirstName(firstName);
        user.setLastName(lastName);
        return user;
    }

    private static Machine machine() {
        Machine machine = new Machine();
        machine.setHostname("LAPTOP-7F3A");
        return machine;
    }
}
