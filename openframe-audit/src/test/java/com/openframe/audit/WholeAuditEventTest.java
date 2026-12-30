package com.openframe.audit;

import com.openframe.audit.targets.AuditTargetRegistry;
import com.openframe.audit.targets.AuditTargetRepository;
import com.openframe.audit.targets.OssAuditTargets;
import com.openframe.core.exception.ForbiddenException;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.user.User;
import com.openframe.data.mapper.AuditEventMapperImpl;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.AuditDocumentConverter;
import com.openframe.data.service.AuditEventProducer;
import com.openframe.data.service.AuditTenantResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.openframe.data.document.audit.AuditAction.AUTH_PASSWORD_RESET_REQUEST;
import static com.openframe.data.document.audit.AuditAction.COMMAND_RUN;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_RUN;
import static com.openframe.data.document.audit.AuditAction.TICKET_NOTE_ADD;
import static com.openframe.data.document.audit.AuditAction.TICKET_REPLY_SEND;
import static com.openframe.data.document.audit.AuditAction.TICKET_TAG_ADD;
import static com.openframe.data.document.audit.AuditAction.TICKET_UPDATE;
import static com.openframe.data.document.audit.AuditActorType.API_KEY;
import static com.openframe.data.document.audit.AuditActorType.END_USER;
import static com.openframe.data.document.audit.AuditActorType.FAE;
import static com.openframe.data.document.audit.AuditActorType.MINGO;
import static com.openframe.data.document.audit.AuditActorType.STAFF;
import static com.openframe.data.document.audit.AuditActorType.SYSTEM;
import static com.openframe.data.document.audit.AuditActorType.USER;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.document.audit.AuditSystemActor.SCRIPT_SCHEDULE_FIRE;
import static com.openframe.data.document.audit.AuditTargetType.DEVICE;
import static com.openframe.data.document.audit.AuditTargetType.SCRIPT_SCHEDULE;
import static com.openframe.data.document.audit.AuditTargetType.TICKET;
import static com.openframe.data.model.audit.AuditConstants.ACTOR_ATTRIBUTE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.data.mongodb.core.query.Criteria.where;

@ExtendWith(MockitoExtension.class)
class WholeAuditEventTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:15:30Z");
    private static final Map<String, Object> COMMAND = Map.of("command", "ipconfig /flushdns");

    @Mock private MongoTemplate mongoTemplate;
    @Mock private UserRepository userRepository;
    @Mock private ApiKeyRepository apiKeyRepository;
    @Mock private AuditEventProducer producer;
    @Captor private ArgumentCaptor<AuditEvent> storedCaptor;

    private AuditRecorder recorder;
    private AuditedMethodRunner runner;

    @BeforeEach
    void setUp() {
        startService(true);
    }

    @AfterEach
    void endRequest() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void run_technicianEditsATicket_storesWhoChangedWhatInWhichTicket() {
        // setup
        technicianSendsARequest();
        ticketIsStored(ticket("Printer broken"), ticket("Printer offline"));
        customerAndDeviceAreStored();
        Map<String, Object> details = Map.of("tagIds", List.of("tag-1"));

        // execution
        runner.run(TICKET_UPDATE, "ticket-1", details, () -> { });

        // verifications
        AuditEvent expected = onTicket(byTechnician("ticket.update"))
                .details(Map.of("tagIds", List.of("tag-1")))
                .changes(Map.of("title", new AuditChange("Printer broken", "Printer offline")))
                .build();
        assertStored(expected);
        assertThat(storedCaptor.getValue()).hasNoNullFieldsOrPropertiesExcept("reason", "onBehalfOfId",
                "onBehalfOfName", "approverId", "approverName", "originTool", "remoteSessionId", "parentEventId",
                "rootEventId");
    }

    @Test
    void run_staffMemberActsInACustomersTenant_storesThemAsStaffInThatTenant() {
        // setup
        Map<String, Object> claims = Map.of(
                "tenant_id", "super-tenant",
                "email", "sam@openframe.ai",
                "roles", List.of("OWNER"),
                "sid", "session-3");
        sendRequest("staff-1", claims);
        User sam = user("super-tenant", "Sam", "Rivera");
        when(userRepository.findById("staff-1")).thenReturn(Optional.empty());
        when(userRepository.findByTenantIdAndId("super-tenant", "staff-1")).thenReturn(Optional.of(sam));
        ticketIsStored(ticket("Printer offline"));
        customerAndDeviceAreStored();

        // execution
        runOnTicket(TICKET_NOTE_ADD, () -> { });

        // verifications
        AuditEvent expected = onTicket(byRequest("ticket.note.add"))
                .actorType(STAFF)
                .actorId("staff-1")
                .actorName("Sam Rivera")
                .actorEmail("sam@openframe.ai")
                .actorRoles(List.of("OWNER"))
                .sessionId("session-3")
                .build();
        assertStored(expected);
    }

    @Test
    void run_endUserRepliesOnATicketWithoutADevice_storesTheirDeviceAndItsCustomer() {
        // setup
        AuditActor endUser = AuditActor.endUser("machine-1", List.of("AGENT"), null);
        deviceSendsARequest().setAttribute(ACTOR_ATTRIBUTE, endUser);
        Ticket withoutDevice =
                Ticket.builder().id("ticket-1").tenantId("tenant-1").title("Printer offline").build();
        ticketIsStored(withoutDevice);
        customerAndDeviceAreStored();

        // execution
        runOnTicket(TICKET_REPLY_SEND, () -> { });

        // verifications
        AuditEvent expected = onTicket(byRequest("ticket.reply.send"))
                .actorType(END_USER)
                .actorId("machine-1")
                .actorName("LAPTOP-7F3A")
                .actorRoles(List.of("AGENT"))
                .build();
        assertStored(expected);
    }

    @Test
    void run_mingoRunsACommandAnotherTechnicianApproved_storesWhoAskedAndWhoApproved() {
        // setup
        approverSendsARequest();
        AuditActor mingo = AuditActor.mingo("user-1").withApproverId("user-2");
        AuditContext approved = recorder.context().withActor(mingo);
        endRequest();
        userIsStored("user-1", "Anna", "Kowalski");
        customerAndDeviceAreStored();

        // execution
        recorder.runInContext(approved, this::runCommandOnDevice);

        // verifications
        AuditEvent expected = onDevice(byRequest("command.run"))
                .actorType(MINGO)
                .actorName("Mingo")
                .actorRoles(List.of())
                .onBehalfOfId("user-1")
                .onBehalfOfName("Anna Kowalski")
                .approverId("user-2")
                .approverName("Ben Nowak")
                .sessionId("session-2")
                .build();
        assertStored(expected);
    }

    @Test
    void run_faeRunsACommandTheEndUserApproved_storesTheirDeviceAsWhoAskedAndWhoApproved() {
        // setup
        deviceSendsARequest();
        AuditActor fae = AuditActor.fae("machine-1").withApproverId("machine-1");
        AuditContext approved = recorder.context().withActor(fae);
        endRequest();
        customerAndDeviceAreStored();

        // execution
        recorder.runInContext(approved, this::runCommandOnDevice);

        // verifications
        AuditEvent expected = commandOfFae().approverId("machine-1").approverName("LAPTOP-7F3A").build();
        assertStored(expected);
    }

    @Test
    void run_faeRunsACommandATechnicianApproved_storesTheDeviceAsWhoAskedAndTheTechnicianAsApprover() {
        // setup
        approverSendsARequest();
        AuditActor fae = AuditActor.fae("machine-1").withApproverId("user-2");
        AuditContext approved = recorder.context().withActor(fae);
        endRequest();
        customerAndDeviceAreStored();

        // execution
        recorder.runInContext(approved, this::runCommandOnDevice);

        // verifications
        AuditEvent expected = commandOfFae()
                .approverId("user-2")
                .approverName("Ben Nowak")
                .sessionId("session-2")
                .build();
        assertStored(expected);
    }

    @Test
    void run_apiKeyAddsANote_storesTheKeyAndItsOwner() {
        // setup
        sendRequest().addHeader("X-API-Key-Id", "key-1");
        ApiKey key = ApiKey.builder()
                .keyId("key-1")
                .name("Billing sync")
                .tenantId("tenant-1")
                .userId("user-1")
                .access(AccessAssignment.builder().roleId("TECHNICIAN").build())
                .build();
        when(apiKeyRepository.findById("key-1")).thenReturn(Optional.of(key));
        userIsStored("user-1", "Anna", "Kowalski");
        ticketIsStored(ticket("Printer offline"));
        customerAndDeviceAreStored();

        // execution
        runOnTicket(TICKET_NOTE_ADD, () -> { });

        // verifications
        AuditEvent expected = onTicket(byRequest("ticket.note.add"))
                .actorType(API_KEY)
                .actorId("key-1")
                .actorName("Billing sync")
                .actorRoles(List.of("TECHNICIAN"))
                .onBehalfOfId("user-1")
                .onBehalfOfName("Anna Kowalski")
                .build();
        assertStored(expected);
    }

    @Test
    void record_scheduledScriptMissedItsDevice_storesTheJobAndWhoItWorksFor() {
        // setup
        ScheduleScript schedule = ScheduleScript.builder()
                .id("schedule-1")
                .tenantId("tenant-1")
                .name("Nightly cleanup")
                .build();
        when(mongoTemplate.findOne(byField("_id", "schedule-1"), ScheduleScript.class)).thenReturn(schedule);
        userIsStored("user-1", "Anna", "Kowalski");
        customerAndDeviceAreStored();
        AuditEntry entry = AuditEntry.builder()
                .action(SCRIPT_SCHEDULE_RUN)
                .outcome(FAILURE)
                .reason("The device did not come online in time")
                .tenantId("tenant-1")
                .targetId("schedule-1")
                .deviceId("machine-1")
                .details(Map.of("machineIds", List.of("machine-1")))
                .build();

        // execution
        recorder.record(entry, AuditActor.system(SCRIPT_SCHEDULE_FIRE, "user-1"));

        // verifications
        AuditEvent expected = onCustomersDevice(event("script_schedule.run"))
                .outcome(FAILURE)
                .reason("The device did not come online in time")
                .actorType(SYSTEM)
                .actorId("script-schedule-fire")
                .actorName("script-schedule-fire")
                .actorRoles(List.of())
                .onBehalfOfId("user-1")
                .onBehalfOfName("Anna Kowalski")
                .targetType(SCRIPT_SCHEDULE)
                .targetId("schedule-1")
                .targetName("Nightly cleanup")
                .details(Map.of("machineIds", List.of("machine-1")))
                .build();
        assertStored(expected);
    }

    @Test
    void record_personNotSignedInAsksForAPasswordReset_storesItInTheTenantOfTheAccount() {
        // setup
        startService(false);
        sendRequest();
        User account = user("tenant-1", "Anna", "Kowalski");
        when(mongoTemplate.findOne(byField("_id", "user-1"), User.class)).thenReturn(account);
        AuditActor notSignedIn = AuditActor.fromUser(null, "anna@acme.com", List.of(), null, "super-tenant");
        AuditEntry entry = AuditEntry.builder()
                .action(AUTH_PASSWORD_RESET_REQUEST)
                .outcome(SUCCESS)
                .targetId("user-1")
                .tenantId("tenant-1")
                .build();

        // execution
        recorder.record(entry, notSignedIn);

        // verifications
        AuditEvent expected = byRequest("auth.password_reset.request")
                .actorType(USER)
                .actorEmail("anna@acme.com")
                .actorRoles(List.of())
                .targetType(AuditTargetType.USER)
                .targetId("user-1")
                .targetName("Anna Kowalski")
                .build();
        assertStored(expected);
    }

    @Test
    void run_actionIsRefused_storesTheReasonTheUserSaw() {
        // setup
        technicianSendsARequest();
        ticketIsStored(ticket("Printer offline"));
        customerAndDeviceAreStored();
        ForbiddenException refusal = new ForbiddenException("Your role does not allow notes");
        Runnable refused = () -> {
            throw refusal;
        };

        // execution
        assertThatThrownBy(() -> runOnTicket(TICKET_NOTE_ADD, refused)).isSameAs(refusal);

        // verifications
        AuditEvent expected = onTicket(byTechnician("ticket.note.add"))
                .outcome(REFUSED)
                .reason("Your role does not allow notes")
                .build();
        assertStored(expected);
    }

    @Test
    void run_actionFails_storesTheFailureWithoutItsTechnicalText() {
        // setup
        technicianSendsARequest();
        ticketIsStored(ticket("Printer offline"));
        customerAndDeviceAreStored();
        IllegalStateException failure = new IllegalStateException("mongodb-0:27017 did not answer");
        Runnable failing = () -> {
            throw failure;
        };

        // execution
        assertThatThrownBy(() -> runOnTicket(TICKET_NOTE_ADD, failing)).isSameAs(failure);

        // verifications
        AuditEvent expected = onTicket(byTechnician("ticket.note.add"))
                .outcome(FAILURE)
                .reason("Something went wrong")
                .build();
        assertStored(expected);
    }

    @Test
    void run_oneActionCausesAnother_linksEachEventToItsCauseAndToTheFirstOne() {
        // setup
        technicianSendsARequest();
        ticketIsStored(ticket("Printer offline"));
        customerAndDeviceAreStored();
        Runnable addNote = () -> runOnTicket(TICKET_NOTE_ADD, () -> { });
        Runnable addTag = () -> runOnTicket(TICKET_TAG_ADD, addNote);

        // execution
        runOnTicket(TICKET_UPDATE, addTag);

        // verifications
        verify(producer, times(3)).send(storedCaptor.capture());
        List<AuditEvent> stored = storedCaptor.getAllValues();
        String tagEventId = stored.get(1).getId();
        String updateEventId = stored.getLast().getId();
        AuditEvent note = onTicket(byTechnician("ticket.note.add"))
                .parentEventId(tagEventId)
                .rootEventId(updateEventId)
                .build();
        AuditEvent tag = onTicket(byTechnician("ticket.tag.add"))
                .parentEventId(updateEventId)
                .rootEventId(updateEventId)
                .build();
        AuditEvent update = onTicket(byTechnician("ticket.update")).build();
        assertThat(stored).usingRecursiveFieldByFieldElementComparatorIgnoringFields("id")
                .containsExactly(note, tag, update);
    }

    @Test
    void run_ticketOfAnotherTenant_storesNothingOfItButItsId() {
        // setup
        startService(false);
        technicianSendsARequest();
        ticketIsStored(ticketOfAnotherTenant("Printer broken"), ticketOfAnotherTenant("Printer offline"));

        // execution
        runner.run(TICKET_UPDATE, "ticket-1", () -> { });

        // verifications
        AuditEvent expected = byTechnician("ticket.update").targetType(TICKET).targetId("ticket-1").build();
        assertStored(expected);
    }

    private void startService(boolean ofOneTenant) {
        AuditTargetRegistry targets = new AuditTargetRegistry(List.of(new OssAuditTargets()));
        AuditDocumentConverter documentConverter = new AuditDocumentConverter(mongoConverter());
        AuditTenantResolver tenantResolver = new AuditTenantResolver(() -> "tenant-1", "super-tenant", ofOneTenant);
        AuditTargetRepository targetRepository =
                new AuditTargetRepository(mongoTemplate, targets, tenantResolver, documentConverter);
        ExceptionHandlerStatuses handlerStatuses = new ExceptionHandlerStatuses(new StaticApplicationContext());
        AuditOutcomeResolver outcomeResolver =
                new AuditOutcomeResolver(List.of(), handlerStatuses, new ObjectMapper());
        AuditClock clock = new FixedClock();
        AuditEventWriter writer = new AuditEventWriter(producer, userRepository, targetRepository, tenantResolver,
                targets, new AuditEventMapperImpl(), clock);
        recorder = new AuditRecorder(apiKeyRepository, tenantResolver, outcomeResolver, writer, clock, true);
        runner = new AuditedMethodRunner(targets, targetRepository, outcomeResolver, recorder, writer,
                documentConverter, true);
    }

    private static MongoConverter mongoConverter() {
        MongoCustomConversions conversions = new MongoCustomConversions(List.of());
        MongoMappingContext mappingContext = new MongoMappingContext();
        mappingContext.setSimpleTypeHolder(conversions.getSimpleTypeHolder());
        MappingMongoConverter converter = new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, mappingContext);
        converter.setCustomConversions(conversions);
        converter.afterPropertiesSet();
        return converter;
    }

    private void technicianSendsARequest() {
        Map<String, Object> claims = Map.of(
                "tenant_id", "tenant-1",
                "email", "anna@acme.com",
                "roles", List.of("ADMIN"),
                "sid", "session-1");
        sendRequest("user-1", claims);
        userIsStored("user-1", "Anna", "Kowalski");
    }

    private void approverSendsARequest() {
        Map<String, Object> claims = Map.of(
                "tenant_id", "tenant-1",
                "roles", List.of("ADMIN"),
                "sid", "session-2");
        sendRequest("user-2", claims);
        userIsStored("user-2", "Ben", "Nowak");
    }

    private static MockHttpServletRequest deviceSendsARequest() {
        Map<String, Object> claims = Map.of(
                "machine_id", "machine-1",
                "roles", List.of("AGENT"));
        return sendRequest("agent-client", claims);
    }

    private static MockHttpServletRequest sendRequest(String subject, Map<String, Object> claims) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(subject)
                .claims(all -> all.putAll(claims))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        return sendRequest();
    }

    private static MockHttpServletRequest sendRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Client-Ip", "203.0.113.5");
        request.addHeader("User-Agent", "Mozilla/5.0");
        request.addHeader("X-Request-Id", "request-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return request;
    }

    private void userIsStored(String id, String firstName, String lastName) {
        User user = user("tenant-1", firstName, lastName);
        when(userRepository.findById(id)).thenReturn(Optional.of(user));
    }

    private static User user(String tenantId, String firstName, String lastName) {
        return User.builder()
                .tenantId(tenantId)
                .firstName(firstName)
                .lastName(lastName)
                .email("email-of-the-record@acme.com")
                .access(AccessAssignment.builder().roleId("ROLE_OF_THE_RECORD").build())
                .build();
    }

    private static Ticket ticketOfAnotherTenant(String title) {
        Ticket ticket = ticket(title);
        ticket.setTenantId("tenant-2");
        return ticket;
    }

    private static Ticket ticket(String title) {
        return Ticket.builder()
                .id("ticket-1")
                .tenantId("tenant-1")
                .title(title)
                .organizationId("org-1")
                .deviceId("machine-1")
                .build();
    }

    private void ticketIsStored(Ticket first, Ticket... next) {
        when(mongoTemplate.findOne(byField("_id", "ticket-1"), Ticket.class)).thenReturn(first, next);
    }

    private static Query byField(String field, String id) {
        return Query.query(where(field).is(id));
    }

    private void customerAndDeviceAreStored() {
        Organization customer =
                Organization.builder().organizationId("org-1").tenantId("tenant-1").name("Globex").build();
        when(mongoTemplate.findOne(byField("organizationId", "org-1"), Organization.class)).thenReturn(customer);
        Machine device = new Machine();
        device.setMachineId("machine-1");
        device.setTenantId("tenant-1");
        device.setOrganizationId("org-1");
        device.setHostname("LAPTOP-7F3A");
        when(mongoTemplate.findOne(byField("machineId", "machine-1"), Machine.class)).thenReturn(device);
    }

    private void runOnTicket(AuditAction action, Runnable work) {
        runner.runWithoutResult(AuditCall.of(action, "ticket-1").withCompare(false), work);
    }

    private void runCommandOnDevice() {
        AuditCall command = AuditCall.of(COMMAND_RUN, "machine-1", COMMAND).withCompare(false);
        runner.runWithoutResult(command, () -> { });
    }

    private static AuditEvent.AuditEventBuilder byTechnician(String action) {
        return byRequest(action)
                .actorType(USER)
                .actorId("user-1")
                .actorName("Anna Kowalski")
                .actorEmail("anna@acme.com")
                .actorRoles(List.of("ADMIN"))
                .sessionId("session-1");
    }

    private static AuditEvent.AuditEventBuilder byRequest(String action) {
        return event(action)
                .sourceIp("203.0.113.5")
                .userAgent("Mozilla/5.0")
                .correlationId("request-1");
    }

    private static AuditEvent.AuditEventBuilder event(String action) {
        return AuditEvent.builder()
                .schemaVersion(1)
                .occurredAt(NOW)
                .action(action)
                .outcome(SUCCESS)
                .tenantId("tenant-1");
    }

    private static AuditEvent.AuditEventBuilder onTicket(AuditEvent.AuditEventBuilder event) {
        return onCustomersDevice(event)
                .targetType(TICKET)
                .targetId("ticket-1")
                .targetName("Printer offline");
    }

    private static AuditEvent.AuditEventBuilder commandOfFae() {
        return onDevice(byRequest("command.run"))
                .actorType(FAE)
                .actorName("Fae")
                .actorRoles(List.of())
                .onBehalfOfId("machine-1")
                .onBehalfOfName("LAPTOP-7F3A");
    }

    private static AuditEvent.AuditEventBuilder onDevice(AuditEvent.AuditEventBuilder event) {
        return onCustomersDevice(event)
                .targetType(DEVICE)
                .targetId("machine-1")
                .targetName("LAPTOP-7F3A")
                .details(COMMAND);
    }

    private static AuditEvent.AuditEventBuilder onCustomersDevice(AuditEvent.AuditEventBuilder event) {
        return event
                .organizationId("org-1")
                .organizationName("Globex")
                .deviceId("machine-1")
                .deviceName("LAPTOP-7F3A");
    }

    private void assertStored(AuditEvent expected) {
        verify(producer).send(storedCaptor.capture());
        assertThat(storedCaptor.getValue()).usingRecursiveComparison().ignoringFields("id").isEqualTo(expected);
    }

    private static class FixedClock extends AuditClock {

        @Override
        public Instant now() {
            return NOW;
        }
    }
}
