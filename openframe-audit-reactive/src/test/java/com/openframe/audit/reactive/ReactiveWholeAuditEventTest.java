package com.openframe.audit.reactive;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.document.user.User;
import com.openframe.data.mapper.AuditEventMapperImpl;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.openframe.data.document.audit.AuditAction.API_KEY_RATE_LIMIT_REFUSE;
import static com.openframe.data.document.audit.AuditAction.AUTH_ACCESS_REFUSE;
import static com.openframe.data.document.audit.AuditAction.REMOTE_TUNNEL_REQUEST;
import static com.openframe.data.document.audit.AuditAction.STAFF_TENANT_ACCESS_START;
import static com.openframe.data.document.audit.AuditActorType.API_KEY;
import static com.openframe.data.document.audit.AuditActorType.DEVICE;
import static com.openframe.data.document.audit.AuditActorType.STAFF;
import static com.openframe.data.document.audit.AuditActorType.USER;
import static com.openframe.data.document.audit.AuditOriginTool.MESHCENTRAL;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReactiveWholeAuditEventTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:15:30Z");
    private static final Map<String, Object> DESKTOP = Map.of(
            "kind", "desktop",
            "relayId", "relay-1");
    private static final Map<String, Object> EXCEEDED_LIMIT = Map.of(
            "metric", "requestsPerMinute",
            "limit", 100);
    private static final AuditRequestInfo SIGNED_IN =
            new AuditRequestInfo("203.0.113.5", "Mozilla/5.0", "request-1", "session-1");
    private static final AuditRequestInfo WITHOUT_SESSION = SIGNED_IN.withSessionId(null);

    @Mock private ReactiveUserRepository userRepository;
    @Mock private ReactiveMachineRepository machineRepository;
    @Mock private ReactiveOrganizationRepository organizationRepository;
    @Mock private ReactiveTenantRepository tenantRepository;
    @Mock private ReactiveAuditWindowRepository auditWindowRepository;
    @Mock private ReactiveAuditEventProducer producer;
    @Captor private ArgumentCaptor<AuditEvent> storedCaptor;

    private ReactiveAuditEventWriter writer;

    @BeforeEach
    void setUp() {
        AuditTenantResolver tenantResolver = new AuditTenantResolver(() -> "tenant-1", "super-tenant", true);
        writer = new ReactiveAuditEventWriter(producer, userRepository, machineRepository, organizationRepository,
                tenantRepository, auditWindowRepository, new AuditEventMapperImpl(), tenantResolver,
                new FixedClock(), true);
    }

    @Test
    void write_technicianOpensADesktop_storesWhoConnectedToWhichDevice() {
        // setup
        AuditActor technician =
                AuditActor.fromUser("user-1", "anna@acme.com", List.of("ADMIN"), "tenant-1", "super-tenant");
        userIsStored("user-1", user("tenant-1", "Anna", "Kowalski"));
        customerAndDeviceAreStored();

        // execution
        store(desktopRequest(), technician, SIGNED_IN);

        // verifications
        AuditEvent expected = onDesktop()
                .actorType(USER)
                .actorId("user-1")
                .actorName("Anna Kowalski")
                .actorEmail("anna@acme.com")
                .actorRoles(List.of("ADMIN"))
                .sessionId("session-1")
                .build();
        assertStored(expected);
        assertThat(storedCaptor.getValue()).hasNoNullFieldsOrPropertiesExcept("reason", "onBehalfOfId",
                "onBehalfOfName", "approverId", "approverName", "parentEventId", "rootEventId", "changes");
    }

    @Test
    void write_staffMemberActsInACustomersTenant_storesThemAsStaffInThatTenant() {
        // setup
        userIsStored("staff-1", user("super-tenant", "Sam", "Rivera"));
        customerAndDeviceAreStored();

        // execution
        store(desktopRequest(), staffMember(), SIGNED_IN);

        // verifications
        AuditEvent expected = byStaffMember(onDesktop()).build();
        assertStored(expected);
    }

    @Test
    void write_staffMemberOpensATenant_storesTheTenantInOpenFramesOwnAccount() {
        // setup
        userIsStored("staff-1", user("super-tenant", "Sam", "Rivera"));
        Tenant acme = Tenant.builder().name("Acme").build();
        when(tenantRepository.findById("tenant-1")).thenReturn(Mono.just(acme));
        AuditEntry entry = AuditEntry.builder()
                .action(STAFF_TENANT_ACCESS_START)
                .outcome(SUCCESS)
                .tenantId("super-tenant")
                .targetId("tenant-1")
                .build();

        // execution
        store(entry, staffMember(), SIGNED_IN);

        // verifications
        AuditEvent expected = byStaffMember(event("staff.tenant_access.start"))
                .tenantId("super-tenant")
                .targetType(AuditTargetType.TENANT)
                .targetId("tenant-1")
                .targetName("Acme")
                .build();
        assertStored(expected);
    }

    @Test
    void write_requestOfADeviceIsRefused_storesTheDeviceItsCustomerAndTheReason() {
        // setup
        customerAndDeviceAreStored();
        AuditEntry entry = AuditEntry.builder()
                .action(AUTH_ACCESS_REFUSE)
                .outcome(REFUSED)
                .reason("The role does not allow this request")
                .targetId("GET /api/users")
                .targetName("GET /api/users")
                .build();

        // execution
        store(entry, AuditActor.fromAgent("machine-1", List.of("AGENT"), null), WITHOUT_SESSION);

        // verifications
        AuditEvent expected = onCustomersDevice(event("auth.access.refuse"))
                .outcome(REFUSED)
                .reason("The role does not allow this request")
                .actorType(DEVICE)
                .actorId("machine-1")
                .actorName("LAPTOP-7F3A")
                .actorRoles(List.of("AGENT"))
                .targetType(AuditTargetType.REQUEST)
                .targetId("GET /api/users")
                .targetName("GET /api/users")
                .build();
        assertStored(expected);
    }

    @Test
    void write_apiKeyIsOverItsLimit_storesTheKeyItsOwnerAndTheReason() {
        // setup
        ApiKey key = ApiKey.builder()
                .keyId("key-1")
                .name("Billing sync")
                .tenantId("tenant-1")
                .userId("user-1")
                .access(AccessAssignment.builder().roleId("TECHNICIAN").build())
                .build();
        userIsStored("user-1", user("tenant-1", "Anna", "Kowalski"));
        AuditEntry entry = AuditEntry.builder()
                .action(API_KEY_RATE_LIMIT_REFUSE)
                .outcome(FAILURE)
                .reason("Too many requests")
                .targetId("key-1")
                .targetName("Billing sync")
                .details(EXCEEDED_LIMIT)
                .build();

        // execution
        store(entry, AuditActor.fromApiKey(key), WITHOUT_SESSION);

        // verifications
        AuditEvent expected = event("api_key.rate_limit.refuse")
                .outcome(FAILURE)
                .reason("Too many requests")
                .actorType(API_KEY)
                .actorId("key-1")
                .actorName("Billing sync")
                .actorRoles(List.of("TECHNICIAN"))
                .onBehalfOfId("user-1")
                .onBehalfOfName("Anna Kowalski")
                .targetType(AuditTargetType.API_KEY)
                .targetId("key-1")
                .targetName("Billing sync")
                .details(EXCEEDED_LIMIT)
                .build();
        assertStored(expected);
    }

    private static AuditActor staffMember() {
        return AuditActor.fromUser("staff-1", "sam@openframe.ai", List.of("OWNER"), "super-tenant", "super-tenant");
    }

    private void userIsStored(String id, User user) {
        when(userRepository.findById(id)).thenReturn(Mono.just(user));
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

    private void customerAndDeviceAreStored() {
        Machine device = new Machine();
        device.setMachineId("machine-1");
        device.setTenantId("tenant-1");
        device.setOrganizationId("org-1");
        device.setHostname("LAPTOP-7F3A");
        when(machineRepository.findByMachineIdIn(Set.of("machine-1"))).thenReturn(Flux.just(device));
        Organization customer = Organization.builder().organizationId("org-1").name("Globex").build();
        when(organizationRepository.findByTenantIdAndOrganizationIdIn("tenant-1", Set.of("org-1")))
                .thenReturn(Flux.just(customer));
    }

    private static AuditEntry desktopRequest() {
        return AuditEntry.builder()
                .action(REMOTE_TUNNEL_REQUEST)
                .outcome(SUCCESS)
                .targetId("machine-1")
                .deviceId("machine-1")
                .originTool(MESHCENTRAL)
                .remoteSessionId("remote-session-1")
                .details(DESKTOP)
                .build();
    }

    private void store(AuditEntry entry, AuditActor actor, AuditRequestInfo requestInfo) {
        Mono<AuditCaller> caller = Mono.just(new AuditCaller(actor, requestInfo, "tenant-1"));
        when(producer.send(any())).thenReturn(Mono.empty());
        writer.write(Mono.just(List.of(entry)), caller).block();
    }

    private static AuditEvent.AuditEventBuilder onDesktop() {
        return onCustomersDevice(event("remote.tunnel.request"))
                .originTool(MESHCENTRAL)
                .remoteSessionId("remote-session-1")
                .targetType(AuditTargetType.DEVICE)
                .targetId("machine-1")
                .targetName("LAPTOP-7F3A")
                .details(DESKTOP);
    }

    private static AuditEvent.AuditEventBuilder onCustomersDevice(AuditEvent.AuditEventBuilder event) {
        return event
                .organizationId("org-1")
                .organizationName("Globex")
                .deviceId("machine-1")
                .deviceName("LAPTOP-7F3A");
    }

    private static AuditEvent.AuditEventBuilder byStaffMember(AuditEvent.AuditEventBuilder event) {
        return event
                .actorType(STAFF)
                .actorId("staff-1")
                .actorName("Sam Rivera")
                .actorEmail("sam@openframe.ai")
                .actorRoles(List.of("OWNER"))
                .sessionId("session-1");
    }

    private static AuditEvent.AuditEventBuilder event(String action) {
        return AuditEvent.builder()
                .schemaVersion(1)
                .occurredAt(NOW)
                .action(action)
                .outcome(SUCCESS)
                .sourceIp("203.0.113.5")
                .userAgent("Mozilla/5.0")
                .correlationId("request-1")
                .tenantId("tenant-1");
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
