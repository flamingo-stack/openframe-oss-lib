package com.openframe.data.reactive.service;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.document.user.User;
import com.openframe.data.mapper.AuditEventMapper;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.audit.AuditRequestInfo;
import com.openframe.data.reactive.repository.device.ReactiveMachineRepository;
import com.openframe.data.reactive.repository.organization.ReactiveOrganizationRepository;
import com.openframe.data.reactive.repository.tenant.ReactiveTenantRepository;
import com.openframe.data.reactive.repository.user.ReactiveUserRepository;
import com.openframe.data.repository.redis.ReactiveAuditWindowRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.AuditTenantResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.util.context.Context;
import reactor.util.context.ContextView;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static com.openframe.data.document.audit.AuditAction.API_KEY_RATE_LIMIT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.AUTH_ACCESS_REFUSE;
import static com.openframe.data.document.audit.AuditAction.STAFF_TENANT_ACCESS_START;
import static com.openframe.data.document.audit.AuditAction.TOOL_ENDPOINT_REFUSE;
import static com.openframe.data.document.audit.AuditActorType.STAFF;
import static com.openframe.data.document.audit.AuditActorType.USER;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.model.audit.AuditConstants.ONCE_WINDOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class ReactiveAuditEventWriterTest {

    private static final AuditRequestInfo REQUEST_INFO =
            new AuditRequestInfo("203.0.113.24", "Mozilla/5.0", "request-1", null);
    private static final String SERVED_TENANT = "tenant-a";
    private static final Instant NOW = Instant.parse("2026-10-28T14:12:00Z");
    private static final AuditActor NAMED_KEY = AuditActor.fromApiKey("key-1", "CI key", List.of("ADMIN"), null, null);
    private static final String RATE_LIMITED_PATH = "/api/v1/devices";
    private static final String RATE_LIMIT_CLAIM =
            "api_key.rate_limit.refuse:REFUSED:/api/v1/devices:API_KEY:key-1";

    @Mock
    private ReactiveUserRepository userRepository;
    @Mock
    private ReactiveMachineRepository machineRepository;
    @Mock
    private ReactiveOrganizationRepository organizationRepository;
    @Mock
    private ReactiveTenantRepository tenantRepository;
    @Mock
    private ReactiveAuditEventProducer producer;
    @Mock
    private ReactiveAuditWindowRepository auditWindowRepository;
    @Mock
    private AuditEventMapper auditEventMapper;
    @Mock
    private AuditTenantResolver tenantResolver;
    @Mock
    private AuditClock auditClock;
    @Captor
    private ArgumentCaptor<AuditEvent> sent;
    @Captor
    private ArgumentCaptor<ContextView> contextOfTheSend;

    private ReactiveAuditEventWriter writer;

    @BeforeEach
    void setUp() {
        writer = writerWith(true);
    }

    @Test
    void writeAll_auditDisabled_recordsNothingAndNeverAsksForTheCaller() {
        Sinks.One<AuditCaller> caller = Sinks.one();

        writerWith(false).writeAll(List.of(entry(AUTH_ACCESS_REFUSE)), caller.asMono()).block();

        assertThat(caller.currentSubscriberCount()).isZero();
        verifyNoInteractions(auditEventMapper);
    }

    @ParameterizedTest
    @EnumSource(value = AuditActorType.class, names = {"USER", "STAFF"})
    void writeAll_personActor_namesEveryEventAfterUserRecord(AuditActorType type) {
        AuditActor person = person(type, "user-1");
        AuditEntry denied = entry(AUTH_ACCESS_REFUSE);
        AuditEntry toolDenied = entry(TOOL_ENDPOINT_REFUSE);
        AuditEvent first = mapped(denied, person, SERVED_TENANT);
        AuditEvent second = mapped(toolDenied, person, SERVED_TENANT);
        when(userRepository.findById("user-1")).thenReturn(Mono.just(user("Anna", "Kowalski")));

        writer.writeAll(List.of(denied, toolDenied), callerOf(person)).block();

        assertThat(sentEvents()).extracting(AuditEvent::getActorName)
                .containsExactly("Anna Kowalski", "Anna Kowalski");
    }

    @Test
    void writeAll_deviceActor_namesEventAfterMachineName() {
        AuditActor agent = AuditActor.fromAgent("machine-1", List.of("AGENT"), null);
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, agent, SERVED_TENANT);
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Mono.just(laptop()));
        when(machineRepository.findByTenantIdAndMachineIdIn(SERVED_TENANT, Set.of("machine-1")))
                .thenReturn(Flux.empty());

        writer.writeAll(List.of(entry), callerOf(agent)).block();

        assertThat(sentEvents()).extracting(AuditEvent::getActorName).containsExactly("LAPTOP-7F3A");
    }

    @Test
    void writeAll_actorWithName_keepsThatName() {
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, NAMED_KEY, SERVED_TENANT);

        writer.writeAll(List.of(entry), callerOf(NAMED_KEY)).block();

        assertThat(sentEvents()).extracting(AuditEvent::getActorName).containsExactly("CI key");
    }

    @Test
    void writeAll_apiKeyActorWithoutName_storesEventWithoutLookup() {
        AuditActor unknownKey = AuditActor.fromApiKey("key-1", null, null, null, null);
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, unknownKey, SERVED_TENANT);

        writer.writeAll(List.of(entry), callerOf(unknownKey)).block();

        verifyNoInteractions(userRepository, machineRepository);
    }

    @Test
    void writeAll_userRecordOfTheEventsTenant_namesTheEvent() {
        AuditActor person = person(USER, "user-1");
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, person, SERVED_TENANT);
        when(userRepository.findById("user-1"))
                .thenReturn(Mono.just(User.builder().firstName("Anna").lastName("Kowalski").tenantId(SERVED_TENANT).build()));

        writer.writeAll(List.of(entry), callerOf(person)).block();

        assertThat(sentEvents()).extracting(AuditEvent::getActorName).containsExactly("Anna Kowalski");
    }

    @Test
    void writeAll_nameLookupFails_storesEventAndLogsFailure(CapturedOutput output) {
        AuditActor person = person(USER, "user-1");
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, person, SERVED_TENANT);
        when(userRepository.findById("user-1"))
                .thenReturn(Mono.error(new DataAccessResourceFailureException("Mongo unreachable")));

        writer.writeAll(List.of(entry), callerOf(person)).block();

        assertThat(sentEvents()).extracting(AuditEvent::getActorName).containsOnlyNulls();
        assertThat(output).contains("Audit lookup of the user name failed, the event is stored without it");
    }

    @Test
    void writeAll_deviceRecordOfAnotherTenant_storesTheEventInTheTenantOfTheDevice() {
        // setup
        AuditActor agent = AuditActor.fromAgent("machine-1", List.of("AGENT"), null);
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, agent.withTokenTenantId("another-tenant"), "another-tenant");
        deviceRecordIsInAnotherTenant();

        // execution
        writer.writeAll(List.of(entry), callerOf(agent)).block();

        // verifications
        assertThat(sentEvents()).extracting(AuditEvent::getTenantId).containsExactly("another-tenant");
    }

    @Test
    void writeAll_staffRecordOfThePlatformTenant_namesTheEventAfterIt() {
        AuditActor staff = person(STAFF, "staff-1");
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, staff, SERVED_TENANT);
        when(tenantResolver.superTenantId()).thenReturn("platform");
        User sam = user("Sam", "Rivera");
        sam.setTenantId("platform");
        when(userRepository.findById("staff-1")).thenReturn(Mono.just(sam));

        writer.writeAll(List.of(entry), callerOf(staff)).block();

        assertThat(sentEvents()).extracting(AuditEvent::getActorName).containsExactly("Sam Rivera");
    }

    @Test
    void writeAll_userRecordOfAnotherTenant_leavesTheEventUnnamed() {
        // setup
        AuditActor person = person(USER, "user-1");
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, person, SERVED_TENANT);
        when(tenantResolver.superTenantId()).thenReturn("platform");
        User foreign = user("Anna", "Kowalski");
        foreign.setTenantId("another-tenant");
        when(userRepository.findById("user-1")).thenReturn(Mono.just(foreign));

        // execution
        writer.writeAll(List.of(entry), callerOf(person)).block();

        // verifications
        assertThat(sentEvents()).extracting(AuditEvent::getActorName).containsOnlyNulls();
    }

    @Test
    void writeAll_entryWithItsOwnTime_keepsThatTime() {
        // setup
        Instant occurredAt = Instant.parse("2026-10-28T13:00:00Z");
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE).toBuilder().occurredAt(occurredAt).build();
        AuditEvent event = AuditEvent.builder().id("event-1").build();
        when(auditEventMapper.toEvent(entry, NAMED_KEY, REQUEST_INFO, SERVED_TENANT, null, null, occurredAt))
                .thenReturn(event);

        // execution
        writer.writeAll(List.of(entry), callerOf(NAMED_KEY)).block();

        // verifications
        assertThat(sentEvents()).containsExactly(event);
    }

    @Test
    void writeAll_deviceActor_isTheDeviceOfTheEvent() {
        // setup
        AuditActor agent = AuditActor.fromAgent("machine-1", List.of("AGENT"), SERVED_TENANT);
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, agent, SERVED_TENANT);
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Mono.empty());
        when(machineRepository.findByTenantIdAndMachineIdIn(SERVED_TENANT, Set.of("machine-1")))
                .thenReturn(Flux.empty());

        // execution
        writer.writeAll(List.of(entry), callerOf(agent)).block();

        // verifications
        assertThat(sentEvents()).extracting(AuditEvent::getDeviceId).containsExactly("machine-1");
    }

    @Test
    void writeAll_deviceActorAndAnotherDevice_keepsTheDeviceOfTheEvent() {
        // setup
        AuditActor agent = AuditActor.fromAgent("machine-1", List.of("AGENT"), SERVED_TENANT);
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, agent, SERVED_TENANT).setDeviceId("machine-2");
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Mono.empty());
        when(machineRepository.findByTenantIdAndMachineIdIn(SERVED_TENANT, Set.of("machine-2")))
                .thenReturn(Flux.empty());

        // execution
        writer.writeAll(List.of(entry), callerOf(agent)).block();

        // verifications
        assertThat(sentEvents()).extracting(AuditEvent::getDeviceId).containsExactly("machine-2");
    }

    @Test
    void writeAll_eventsOfTwoDevices_describesEachByItsOwnMachineAndOrganization() {
        // setup
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        AuditEntry other = entry(TOOL_ENDPOINT_REFUSE);
        mapped(entry, NAMED_KEY, SERVED_TENANT).setDeviceId("machine-1");
        mapped(other, NAMED_KEY, SERVED_TENANT).setDeviceId("machine-2");
        when(machineRepository.findByTenantIdAndMachineIdIn(SERVED_TENANT, Set.of("machine-1", "machine-2")))
                .thenReturn(Flux.just(machine("machine-2", "SRV-DB", "org-2"),
                        machine("machine-1", "LAPTOP-7F3A", "org-1")));
        when(organizationRepository.findByTenantIdAndOrganizationIdIn(SERVED_TENANT, Set.of("org-1", "org-2")))
                .thenReturn(Flux.just(organization("org-2", "Globex"), organization("org-1", "Acme")));

        // execution
        writer.writeAll(List.of(entry, other), callerOf(NAMED_KEY)).block();

        // verifications
        assertThat(sentEvents()).extracting(AuditEvent::getDeviceName, AuditEvent::getOrganizationId,
                        AuditEvent::getOrganizationName)
                .containsExactly(tuple("LAPTOP-7F3A", "org-1", "Acme"), tuple("SRV-DB", "org-2", "Globex"));
    }

    @Test
    void writeAll_deviceIsTheTarget_namesTheTargetAfterIt() {
        // setup
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        AuditEvent event = mapped(entry, NAMED_KEY, SERVED_TENANT);
        event.setDeviceId("machine-1");
        event.setTargetType(AuditTargetType.DEVICE);
        event.setTargetId("machine-1");
        when(machineRepository.findByTenantIdAndMachineIdIn(SERVED_TENANT, Set.of("machine-1")))
                .thenReturn(Flux.just(machine("machine-1", "LAPTOP-7F3A", null)));

        // execution
        writer.writeAll(List.of(entry), callerOf(NAMED_KEY)).block();

        // verifications
        assertThat(sentEvents()).extracting(AuditEvent::getTargetName).containsExactly("LAPTOP-7F3A");
    }

    @Test
    void writeAll_anotherDeviceIsTheTarget_leavesTheTargetUnnamed() {
        // setup
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        AuditEvent event = mapped(entry, NAMED_KEY, SERVED_TENANT);
        event.setDeviceId("machine-1");
        event.setTargetType(AuditTargetType.DEVICE);
        event.setTargetId("machine-2");
        when(machineRepository.findByTenantIdAndMachineIdIn(SERVED_TENANT, Set.of("machine-1")))
                .thenReturn(Flux.just(machine("machine-1", "LAPTOP-7F3A", null)));

        // execution
        writer.writeAll(List.of(entry), callerOf(NAMED_KEY)).block();

        // verifications
        assertThat(sentEvents()).extracting(AuditEvent::getDeviceName, AuditEvent::getTargetName)
                .containsExactly(tuple("LAPTOP-7F3A", null));
    }

    @Test
    void writeAll_tenantIsTheTarget_namesTheTargetAfterIt() {
        // setup
        AuditEntry entry = entry(STAFF_TENANT_ACCESS_START);
        AuditEvent event = mapped(entry, NAMED_KEY, SERVED_TENANT);
        event.setTargetType(AuditTargetType.TENANT);
        event.setTargetId("tenant-b");
        when(tenantRepository.findById("tenant-b")).thenReturn(Mono.just(Tenant.builder().name("Acme MSP").build()));

        // execution
        writer.writeAll(List.of(entry), callerOf(NAMED_KEY)).block();

        // verifications
        assertThat(sentEvents()).extracting(AuditEvent::getTargetName).containsExactly("Acme MSP");
    }

    @Test
    void writeAll_apiKeyActorWithOwner_namesOnBehalfOfAfterOwnerRecord() {
        AuditActor keyOfOwner = AuditActor.fromApiKey("key-1", "CI key", List.of("ADMIN"), null, "user-7");
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, keyOfOwner, SERVED_TENANT);
        when(userRepository.findById("user-7")).thenReturn(Mono.just(user("Ben", "Ortiz")));

        writer.writeAll(List.of(entry), callerOf(keyOfOwner)).block();

        assertThat(sentEvents()).extracting(AuditEvent::getOnBehalfOfName).containsExactly("Ben Ortiz");
    }

    @Test
    void writeAll_faeActor_namesOnBehalfOfAfterMachineName() {
        AuditActor fae = AuditActor.fae("machine-1");
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, fae, SERVED_TENANT);
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Mono.just(laptop()));

        writer.writeAll(List.of(entry), callerOf(fae)).block();

        assertThat(sentEvents()).extracting(AuditEvent::getOnBehalfOfName).containsExactly("LAPTOP-7F3A");
    }

    @Test
    void writeAll_callerFails_completesAndLogsFailure(CapturedOutput output) {
        writer.writeAll(List.of(entry(AUTH_ACCESS_REFUSE)),
                Mono.error(new IllegalArgumentException("Unsupported roles claim"))).block();

        assertThat(output).contains("Audit event not recorded for auth.access.refuse");
    }

    @Test
    void writeOnce_auditDisabled_recordsNothingAndNeverAsksForTheCaller() {
        Sinks.One<AuditCaller> caller = Sinks.one();

        writerWith(false)
                .writeOnce(entry(API_KEY_RATE_LIMIT_REFUSE), caller.asMono(), RATE_LIMITED_PATH)
                .block();

        assertThat(caller.currentSubscriberCount()).isZero();
        verifyNoInteractions(auditWindowRepository, auditEventMapper);
    }

    @Test
    void writeOnce_firstEventInWindow_storesEvent() {
        AuditEntry entry = entry(API_KEY_RATE_LIMIT_REFUSE);
        when(auditWindowRepository.claim(RATE_LIMIT_CLAIM, ONCE_WINDOW, SERVED_TENANT)).thenReturn(Mono.just(true));
        mapped(entry, NAMED_KEY, SERVED_TENANT);

        writer.writeOnce(entry, callerOf(NAMED_KEY), RATE_LIMITED_PATH).block();

        assertThat(sentEvents()).extracting(AuditEvent::getAction).containsExactly("api_key.rate_limit.refuse");
    }

    @Test
    void writeOnce_sameKeyWithAnotherOutcome_claimsItUnderItsOwnKey() {
        AuditEntry failed = AuditEntry.builder().action(API_KEY_RATE_LIMIT_REFUSE).outcome(FAILURE).build();
        when(auditWindowRepository.claim("api_key.rate_limit.refuse:FAILURE:/api/v1/devices:API_KEY:key-1", ONCE_WINDOW,
                SERVED_TENANT)).thenReturn(Mono.just(true));
        mapped(failed, NAMED_KEY, SERVED_TENANT);

        writer.writeOnce(failed, callerOf(NAMED_KEY), RATE_LIMITED_PATH).block();

        assertThat(sentEvents()).hasSize(1);
    }

    @Test
    void writeOnce_claimedByAnotherPod_recordsNothing() {
        when(auditWindowRepository.claim(RATE_LIMIT_CLAIM, ONCE_WINDOW, SERVED_TENANT)).thenReturn(Mono.just(false));

        writer.writeOnce(entry(API_KEY_RATE_LIMIT_REFUSE), callerOf(NAMED_KEY), RATE_LIMITED_PATH).block();

        verifyNoInteractions(auditEventMapper);
    }

    @Test
    void writeOnce_sameSessionInAnotherTenant_claimsItUnderEachServedTenant() {
        AuditActor staff = new AuditActor(STAFF, "staff-1", "Sam Rivera", "sam@flamingo.test", List.of("ADMIN"),
                "platform", null, null);
        AuditEntry entry = AuditEntry.builder().action(STAFF_TENANT_ACCESS_START).outcome(SUCCESS).build();
        String claim = "staff.tenant_access.start:SUCCESS:session-1:STAFF:staff-1";
        when(tenantResolver.superTenantId()).thenReturn("platform");
        when(auditWindowRepository.claim(claim, ONCE_WINDOW, "tenant-a")).thenReturn(Mono.just(true));
        when(auditWindowRepository.claim(claim, ONCE_WINDOW, "tenant-b")).thenReturn(Mono.just(true));
        mapped(entry, staff, "tenant-a");
        mapped(entry, staff, "tenant-b");

        writer.writeOnce(entry, Mono.just(new AuditCaller(staff, REQUEST_INFO, "tenant-a")), "session-1").block();
        writer.writeOnce(entry, Mono.just(new AuditCaller(staff, REQUEST_INFO, "tenant-b")), "session-1").block();

        assertThat(sentEvents()).extracting(AuditEvent::getTenantId)
                .containsExactly("tenant-a", "tenant-b");
    }

    @Test
    void writeOnce_dedupeStoreUnreachable_storesEventAndLogsFailure(CapturedOutput output) {
        AuditEntry entry = entry(API_KEY_RATE_LIMIT_REFUSE);
        when(auditWindowRepository.claim(RATE_LIMIT_CLAIM, ONCE_WINDOW, SERVED_TENANT))
                .thenReturn(Mono.error(new RedisConnectionFailureException("Redis unreachable")));
        mapped(entry, NAMED_KEY, SERVED_TENANT);

        writer.writeOnce(entry, callerOf(NAMED_KEY), RATE_LIMITED_PATH).block();

        assertThat(sentEvents()).extracting(AuditEvent::getAction).containsExactly("api_key.rate_limit.refuse");
        assertThat(output).contains("Audit dedupe lookup failed, the event is recorded");
    }

    @Test
    void writeOnce_claimThrowsBeforeItReachesTheStore_storesEventAndLogsFailure(CapturedOutput output) {
        AuditEntry entry = entry(API_KEY_RATE_LIMIT_REFUSE);
        when(auditWindowRepository.claim(RATE_LIMIT_CLAIM, ONCE_WINDOW, SERVED_TENANT))
                .thenThrow(new IllegalStateException("Missing required openframe.redis.tenant-id"));
        mapped(entry, NAMED_KEY, SERVED_TENANT);

        writer.writeOnce(entry, callerOf(NAMED_KEY), RATE_LIMITED_PATH).block();

        assertThat(sentEvents()).extracting(AuditEvent::getAction).containsExactly("api_key.rate_limit.refuse");
        assertThat(output).contains("Audit dedupe lookup failed, the event is recorded");
    }

    @Test
    void writeOnce_claimFailsWithAnErrorTheStoreDidNotTranslate_storesEvent() {
        AuditEntry entry = entry(API_KEY_RATE_LIMIT_REFUSE);
        when(auditWindowRepository.claim(RATE_LIMIT_CLAIM, ONCE_WINDOW, SERVED_TENANT))
                .thenReturn(Mono.error(new IOException("Connection reset by peer")));
        mapped(entry, NAMED_KEY, SERVED_TENANT);

        writer.writeOnce(entry, callerOf(NAMED_KEY), RATE_LIMITED_PATH).block();

        assertThat(sentEvents()).extracting(AuditEvent::getAction).containsExactly("api_key.rate_limit.refuse");
    }

    @Test
    void writeAll_requestCancelledBeforeTheCallerIsKnown_stillStoresTheEvent() {
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        Sinks.One<AuditCaller> caller = Sinks.one();
        AuditEvent event = mapped(entry, NAMED_KEY, SERVED_TENANT);

        writer.writeAll(List.of(entry), caller.asMono()).subscribe().dispose();
        caller.tryEmitValue(new AuditCaller(NAMED_KEY, REQUEST_INFO, SERVED_TENANT));

        verify(producer, timeout(5_000)).send(eq(event), any());
    }

    @Test
    void writeAll_callerReadFromTheRequestContext_seesThatContext() {
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, NAMED_KEY, SERVED_TENANT);
        Mono<AuditCaller> callerInContext = Mono.deferContextual(context -> Mono.just(context.get("caller")));

        writer.writeAll(List.of(entry), callerInContext)
                .contextWrite(Context.of("caller", new AuditCaller(NAMED_KEY, REQUEST_INFO, SERVED_TENANT)))
                .block();

        assertThat(sentEvents()).extracting(AuditEvent::getAction).containsExactly("auth.access.refuse");
    }

    @Test
    void writeAll_requestOfAnEnvironment_sendsTheEventInTheContextOfThatRequest() {
        // setup
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        AuditEvent event = mapped(entry, NAMED_KEY, SERVED_TENANT);

        // execution
        writer.writeAll(List.of(entry), callerOf(NAMED_KEY)).contextWrite(Context.of("sharedDomain", "qa")).block();

        // verifications
        verify(producer).send(eq(event), contextOfTheSend.capture());
        assertThat(contextOfTheSend.getValue().<String>get("sharedDomain")).isEqualTo("qa");
    }

    @Test
    void writeOnce_deviceRecordOfAnotherTenant_storesTheEventInTheTenantOfTheDevice() {
        // setup
        AuditActor agent = AuditActor.fromAgent("machine-1", List.of("AGENT"), null);
        AuditEntry entry = entry(AUTH_ACCESS_REFUSE);
        mapped(entry, agent.withTokenTenantId("another-tenant"), "another-tenant");
        deviceRecordIsInAnotherTenant();
        when(auditWindowRepository.claim("auth.access.refuse:REFUSED:/api/v1/devices:DEVICE:machine-1", ONCE_WINDOW,
                "another-tenant")).thenReturn(Mono.just(true));

        // execution
        writer.writeOnce(entry, callerOf(agent), RATE_LIMITED_PATH).block();

        // verifications
        assertThat(sentEvents()).extracting(AuditEvent::getTenantId).containsExactly("another-tenant");
    }

    @Test
    void writeOnce_callerFails_completesAndLogsFailure(CapturedOutput output) {
        writer.writeOnce(entry(API_KEY_RATE_LIMIT_REFUSE),
                Mono.error(new IllegalArgumentException("Unsupported roles claim")), RATE_LIMITED_PATH)
                .block();

        assertThat(output).contains("Audit event not recorded for api_key.rate_limit.refuse");
    }

    private ReactiveAuditEventWriter writerWith(boolean enabled) {
        return new ReactiveAuditEventWriter(producer, userRepository, machineRepository, organizationRepository,
                tenantRepository, auditWindowRepository, auditEventMapper, tenantResolver, auditClock, enabled);
    }

    private List<AuditEvent> sentEvents() {
        verify(producer, atLeastOnce()).send(sent.capture(), any());
        return sent.getAllValues();
    }

    private AuditEvent mapped(AuditEntry entry, AuditActor actor, String tenantId) {
        AuditEvent event = AuditEvent.builder().action(entry.getAction().getName()).tenantId(tenantId).build();
        when(auditClock.now()).thenReturn(NOW);
        when(auditEventMapper.toEvent(entry, actor, REQUEST_INFO, tenantId, null, null, NOW)).thenReturn(event);
        return event;
    }

    private void deviceRecordIsInAnotherTenant() {
        Machine foreign = laptop();
        foreign.setTenantId("another-tenant");
        when(machineRepository.findByMachineId("machine-1")).thenReturn(Mono.just(foreign));
        when(machineRepository.findByTenantIdAndMachineIdIn("another-tenant", Set.of("machine-1")))
                .thenReturn(Flux.empty());
    }

    private static Mono<AuditCaller> callerOf(AuditActor actor) {
        return Mono.just(new AuditCaller(actor, REQUEST_INFO, SERVED_TENANT));
    }

    private static AuditEntry entry(AuditAction action) {
        return AuditEntry.builder().action(action).outcome(REFUSED).build();
    }

    private static AuditActor person(AuditActorType type, String id) {
        return new AuditActor(type, id, null, null, List.of(), null, null, null);
    }

    private static User user(String firstName, String lastName) {
        return User.builder().firstName(firstName).lastName(lastName).build();
    }

    private static Machine machine(String machineId, String hostname, String organizationId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setHostname(hostname);
        machine.setOrganizationId(organizationId);
        return machine;
    }

    private static Organization organization(String organizationId, String name) {
        return Organization.builder().organizationId(organizationId).name(name).build();
    }

    private static Machine laptop() {
        Machine machine = new Machine();
        machine.setHostname("LAPTOP-7F3A");
        return machine;
    }
}
