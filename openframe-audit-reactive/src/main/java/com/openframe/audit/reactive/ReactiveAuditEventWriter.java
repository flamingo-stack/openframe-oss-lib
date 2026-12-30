package com.openframe.audit.reactive;

import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.document.user.User;
import com.openframe.data.mapper.AuditEventMapper;
import com.openframe.data.mapper.AuditEventMapper.AuditEventMappingContext;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.reactive.repository.device.ReactiveMachineRepository;
import com.openframe.data.reactive.repository.organization.ReactiveOrganizationRepository;
import com.openframe.data.reactive.repository.tenant.ReactiveTenantRepository;
import com.openframe.data.reactive.repository.user.ReactiveUserRepository;
import com.openframe.data.repository.redis.ReactiveAuditWindowRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.AuditTenantResolver;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditActorType.STAFF;
import static com.openframe.data.document.audit.AuditActorType.USER;
import static com.openframe.data.model.audit.AuditConstants.ONCE_WINDOW;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReactiveAuditEventWriter {

    private final ReactiveAuditEventProducer producer;
    private final ReactiveUserRepository userRepository;
    private final ReactiveMachineRepository machineRepository;
    private final ReactiveOrganizationRepository organizationRepository;
    private final ReactiveTenantRepository tenantRepository;
    private final ReactiveAuditWindowRepository auditWindowRepository;
    private final AuditEventMapper auditEventMapper;
    private final AuditTenantResolver tenantResolver;
    private final AuditClock auditClock;
    @Getter
    @Value("${openframe.audit.enabled}")
    private final boolean enabled;

    public Mono<Void> write(Mono<List<AuditEntry>> entries, Mono<AuditCaller> caller) {
        if (!enabled) {
            return Mono.empty();
        }
        Mono<Void> sent = entries
                .filter(Predicate.not(List::isEmpty))
                .flatMap(foundEntries -> buildAndSend(foundEntries, caller))
                .doOnError(e -> log.error("Audit event not recorded, its data could not be read", e))
                .onErrorComplete();
        return runInBackground(sent);
    }

    private static Mono<Void> runInBackground(Mono<Void> work) {
        return Mono.deferContextual(requestContext ->
                Mono.fromRunnable(() -> work.contextWrite(requestContext).subscribe()));
    }

    public Mono<Void> writeOnce(AuditEntry entry, Mono<AuditCaller> caller, String key) {
        return writeAllOnce(entry, caller, key, Mono.just(List.of(entry)));
    }

    public Mono<Void> writeAllOnce(AuditEntry entry, Mono<AuditCaller> caller, String key,
                                   Mono<List<AuditEntry>> entriesToStore) {
        if (!enabled) {
            return Mono.empty();
        }
        Mono<Void> sent = caller
                .flatMap(knownCaller -> sendIfFirstInWindow(entry, knownCaller, key, entriesToStore))
                .onErrorResume(e -> logNotRecorded(entry, e));
        return runInBackground(sent);
    }

    private Mono<Void> sendIfFirstInWindow(AuditEntry entry, AuditCaller caller, String key,
                                           Mono<List<AuditEntry>> entriesToStore) {
        return isFirstEventInWindow(entry, caller, key)
                .filter(Boolean::booleanValue)
                .flatMap(_ -> entriesToStore)
                .flatMap(entries -> buildAndSend(entries, Mono.just(caller)));
    }

    private Mono<Boolean> isFirstEventInWindow(AuditEntry entry, AuditCaller caller, String key) {
        String windowKey = String.join(":", entry.getAction().getName(), entry.getOutcome().name(), key,
                caller.actor().identity());
        String tenantId = tenantOf(entry, caller);
        return Mono.defer(() -> auditWindowRepository.claim(windowKey, ONCE_WINDOW, tenantId))
                .doOnError(failure -> log.error("Check for a repeated audit event failed, the event is stored anyway", failure))
                .onErrorReturn(true);
    }

    private String tenantOf(AuditEntry entry, AuditCaller caller) {
        return caller.actor().tenantFor(entry.getTenantId(), tenantResolver.superTenantId(), caller::servedTenantId);
    }

    private Mono<Void> buildAndSend(List<AuditEntry> entries, Mono<AuditCaller> caller) {
        return caller
                .flatMap(knownCaller -> buildEvents(entries, knownCaller))
                .flatMap(this::fillNamesAndSend)
                .onErrorResume(e -> logNotRecorded(entries.getFirst(), e));
    }

    private Mono<List<AuditEvent>> buildEvents(List<AuditEntry> entries, AuditCaller caller) {
        entries.forEach(AuditEntry::requireOutcome);
        return findDevices(entries, caller.actor())
                .map(machineById -> toEvents(entries, caller, machineById));
    }

    private Mono<Map<String, Machine>> findDevices(List<AuditEntry> entries, AuditActor actor) {
        Stream<String> deviceOfActor = actor.isOnDevice() ? Stream.of(actor.id()) : Stream.empty();
        Set<String> machineIds = Stream.concat(deviceOfActor, entries.stream().map(AuditEntry::getDeviceId))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (machineIds.isEmpty()) {
            return Mono.just(Map.of());
        }
        return tryFind("devices", machineRepository.findByMachineIdIn(machineIds).collectMap(Machine::getMachineId))
                .defaultIfEmpty(Map.of());
    }

    private List<AuditEvent> toEvents(List<AuditEntry> entries, AuditCaller caller, Map<String, Machine> machineById) {
        AuditCaller callerWithTenant = fillTenantFromDevice(caller, machineById);
        List<AuditEvent> events = entries.stream()
                .map(entry -> eventOf(entry, callerWithTenant))
                .toList();
        events.forEach(event -> fillDeviceFields(event, machineById));
        return events;
    }

    private static AuditCaller fillTenantFromDevice(AuditCaller caller, Map<String, Machine> machineById) {
        AuditActor actor = caller.actor();
        if (!actor.isOnDevice() || StringUtils.hasText(actor.tokenTenantId())) {
            return caller;
        }
        Machine machine = machineById.get(actor.id());
        return machine == null ? caller : caller.withActor(actor.withTokenTenantId(machine.getTenantId()));
    }

    private AuditEvent eventOf(AuditEntry entry, AuditCaller caller) {
        AuditActor actor = caller.actor();
        AuditEventMappingContext context = AuditEventMappingContext.builder()
                .requestInfo(caller.requestInfo())
                .tenantId(tenantOf(entry, caller))
                .occurredAt(auditClock.now())
                .build();
        AuditEvent event = auditEventMapper.toEvent(entry, actor, context);
        if (actor.isOnDevice() && event.getDeviceId() == null) {
            event.setDeviceId(actor.id());
        }
        return event;
    }

    private static void fillDeviceFields(AuditEvent event, Map<String, Machine> machineById) {
        String machineId = event.getDeviceId();
        Machine machine = machineId == null ? null : machineById.get(machineId);
        if (machine == null || !Objects.equals(machine.getTenantId(), event.getTenantId())) {
            return;
        }
        event.setDeviceName(machine.deviceName());
        event.setOrganizationId(machine.getOrganizationId());
        if (machineId.equals(event.getActorId())) {
            event.setActorName(machine.deviceName());
        }
        if (machineId.equals(event.getTargetId())) {
            event.setTargetName(machine.deviceName());
        }
    }

    private Mono<Void> fillNamesAndSend(List<AuditEvent> events) {
        AuditEvent firstEvent = events.getFirst();
        Mono<User> actorUser = findUserOfActor(firstEvent)
                .doOnNext(user -> fillUserFields(events, user, ReactiveAuditEventWriter::fillActorNameAndRoles));
        Mono<User> onBehalfOfUser = findOnBehalfOfUser(firstEvent)
                .doOnNext(user -> fillUserFields(events, user, ReactiveAuditEventWriter::fillOnBehalfOfName));
        Mono<List<Organization>> organizations = findOrganizations(events)
                .doOnNext(found -> fillOrganizationNames(events, found));
        Mono<Tenant> targetTenant = findTargetTenant(firstEvent)
                .doOnNext(tenant -> firstEvent.setTargetName(tenant.getName()));
        return Mono.when(actorUser, onBehalfOfUser, organizations, targetTenant)
                .thenMany(Flux.fromIterable(events))
                .flatMap(producer::send)
                .then();
    }

    private Mono<User> findUserOfActor(AuditEvent event) {
        boolean person = event.getActorType() == USER || event.getActorType() == STAFF;
        return person ? findUser(event.getActorId()) : Mono.empty();
    }

    private Mono<User> findUser(String userId) {
        return tryFind("user", userRepository.findById(userId));
    }

    private void fillUserFields(List<AuditEvent> events, User user, BiConsumer<AuditEvent, User> fillFields) {
        events.stream()
                .filter(event -> isOfSameTenantOrStaff(user, event))
                .forEach(event -> fillFields.accept(event, user));
    }

    private boolean isOfSameTenantOrStaff(User user, AuditEvent event) {
        return Objects.equals(user.getTenantId(), event.getTenantId())
                || tenantResolver.superTenantId().equals(user.getTenantId());
    }

    private static void fillActorNameAndRoles(AuditEvent event, User user) {
        event.setActorName(user.fullName());
        if (CollectionUtils.isEmpty(event.getActorRoles())) {
            event.setActorRoles(user.effectiveRoles());
        }
    }

    private Mono<User> findOnBehalfOfUser(AuditEvent event) {
        return event.getOnBehalfOfId() == null ? Mono.empty() : findUser(event.getOnBehalfOfId());
    }

    private static void fillOnBehalfOfName(AuditEvent event, User user) {
        event.setOnBehalfOfName(user.fullName());
    }

    private Mono<List<Organization>> findOrganizations(List<AuditEvent> events) {
        Set<String> organizationIds = events.stream()
                .map(AuditEvent::getOrganizationId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (organizationIds.isEmpty()) {
            return Mono.empty();
        }
        String tenantId = events.getFirst().getTenantId();
        Mono<List<Organization>> organizations = organizationRepository
                .findByTenantIdAndOrganizationIdIn(tenantId, organizationIds)
                .collectList();
        return tryFind("organization names", organizations);
    }

    private static void fillOrganizationNames(List<AuditEvent> events, List<Organization> organizations) {
        Map<String, String> nameById = organizations.stream()
                .collect(Collectors.toMap(Organization::getOrganizationId, Organization::getName));
        events.forEach(event -> event.setOrganizationName(nameById.get(event.getOrganizationId())));
    }

    private Mono<Tenant> findTargetTenant(AuditEvent event) {
        return event.getTargetType() == AuditTargetType.TENANT
                ? tryFind("tenant name", tenantRepository.findById(event.getTargetId()))
                : Mono.empty();
    }

    public static <T> Mono<T> tryFind(String what, Mono<T> query) {
        return query
                .doOnError(DataAccessException.class,
                        e -> log.error("Audit lookup of the {} failed, the event is stored without it", what, e))
                .onErrorComplete(DataAccessException.class);
    }

    private static Mono<Void> logNotRecorded(AuditEntry entry, Throwable e) {
        log.error("Audit event not recorded for {}", entry.getAction().getName(), e);
        return Mono.empty();
    }
}
