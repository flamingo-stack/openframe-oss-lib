package com.openframe.audit.reactive;

import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserStatus;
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
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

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
                .flatMap(foundEntries -> findCallerAndSend(foundEntries, caller))
                .doOnError(e -> log.error("Audit event not recorded, its data could not be read", e))
                .onErrorComplete();
        return runInBackground(sent);
    }

    private Mono<Void> findCallerAndSend(List<AuditEntry> entries, Mono<AuditCaller> caller) {
        return caller
                .flatMap(knownCaller -> findTenantAndSend(entries, knownCaller))
                .onErrorResume(e -> logNotRecorded(entries.getFirst(), e));
    }

    private static Mono<Void> logNotRecorded(AuditEntry entry, Throwable e) {
        log.error("Audit event not recorded for {}", entry.getAction().getName(), e);
        return Mono.empty();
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
                .flatMap(knownCaller -> buildAndSendOnce(entry, knownCaller, key, entriesToStore))
                .onErrorResume(e -> logNotRecorded(entry, e));
        return runInBackground(sent);
    }

    private Mono<Void> buildAndSendOnce(AuditEntry entry, AuditCaller caller, String key,
                                        Mono<List<AuditEntry>> entriesToStore) {
        return isFirstEventInWindow(entry, caller, key)
                .filter(Boolean::booleanValue)
                .flatMap(_ -> entriesToStore)
                .flatMap(entries -> findTenantAndSend(entries, caller));
    }

    private Mono<Boolean> isFirstEventInWindow(AuditEntry entry, AuditCaller caller, String key) {
        String windowKey = String.join(":", entry.getAction().getName(), entry.getOutcome().name(), key,
                caller.actor().identity());
        String tenantId = tenantOf(entry, caller);
        return Mono.defer(() -> auditWindowRepository.claim(windowKey, ONCE_WINDOW, tenantId))
                .onErrorResume(ReactiveAuditEventWriter::treatAsFirst);
    }

    private String tenantOf(AuditEntry entry, AuditCaller caller) {
        return caller.actor().tenantFor(entry.getTenantId(), tenantResolver.superTenantId(), caller::servedTenantId);
    }

    private static Mono<Boolean> treatAsFirst(Throwable failure) {
        log.error("Check for a repeated audit event failed, the event is stored anyway", failure);
        return Mono.just(true);
    }

    private Mono<Void> findTenantAndSend(List<AuditEntry> entries, AuditCaller caller) {
        entries.forEach(AuditEntry::requireOutcome);
        boolean tenantGiven = StringUtils.hasText(entries.getFirst().getTenantId());
        Mono<AuditCaller> callerWithTenant = tenantGiven ? Mono.just(caller) : withTenantOfDevice(caller);
        return callerWithTenant.flatMap(knownCaller -> buildAndSend(entries, knownCaller));
    }

    private Mono<AuditCaller> withTenantOfDevice(AuditCaller caller) {
        AuditActor actor = caller.actor();
        if (!actor.isOnDevice() || StringUtils.hasText(actor.tokenTenantId())) {
            return Mono.just(caller);
        }
        return tryFind("tenant of the device", machineRepository.findByMachineId(actor.id()))
                .mapNotNull(Machine::getTenantId)
                .map(tenantId -> caller.withActor(actor.withTokenTenantId(tenantId)))
                .defaultIfEmpty(caller);
    }

    private Mono<Void> buildAndSend(List<AuditEntry> entries, AuditCaller caller) {
        AuditActor actor = caller.actor();
        List<AuditEvent> events = entries.stream()
                .map(entry -> eventOf(entry, caller))
                .toList();
        Mono<User> actorUser = actorUserOf(actor)
                .doOnNext(user -> fillFromUser(events, user, ReactiveAuditEventWriter::setActorNameAndRoles))
                .doOnNext(user -> fillFromUser(events, user, ReactiveAuditEventWriter::removeEmailOfDeletedAccount));
        Mono<User> onBehalfOfUser = onBehalfOfUserOf(actor)
                .doOnNext(user -> fillFromUser(events, user, ReactiveAuditEventWriter::setOnBehalfOfName));
        Mono<Void> devicesAndOrganizations =
                fillFromDevices(events).then(Mono.defer(() -> fillOrganizationNames(events)));
        return Mono.when(actorUser, onBehalfOfUser, devicesAndOrganizations, fillTargetTenantNames(events))
                .thenMany(Flux.fromIterable(events))
                .flatMap(producer::send)
                .then();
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

    private Mono<User> actorUserOf(AuditActor actor) {
        boolean person = actor.type() == USER || actor.type() == STAFF;
        return person ? findUser(actor.id()) : Mono.empty();
    }

    private Mono<User> findUser(String userId) {
        return tryFind("user", userRepository.findById(userId));
    }

    private void fillFromUser(List<AuditEvent> events, User user, BiConsumer<AuditEvent, User> setFields) {
        events.stream()
                .filter(event -> isOfSameTenantOrStaff(user, event))
                .forEach(event -> setFields.accept(event, user));
    }

    private boolean isOfSameTenantOrStaff(User user, AuditEvent event) {
        String tenantId = user.getTenantId();
        return tenantId == null || tenantId.equals(event.getTenantId())
                || tenantId.equals(tenantResolver.superTenantId());
    }

    private static void setActorNameAndRoles(AuditEvent event, User user) {
        event.setActorName(user.fullName());
        if (CollectionUtils.isEmpty(event.getActorRoles())) {
            event.setActorRoles(user.heldRoles());
        }
    }

    private static void removeEmailOfDeletedAccount(AuditEvent event, User user) {
        if (user.getStatus() == UserStatus.SELF_DELETED) {
            event.setActorEmail(null);
        }
    }

    private Mono<User> onBehalfOfUserOf(AuditActor actor) {
        return actor.onBehalfOfId() == null ? Mono.empty() : findUser(actor.onBehalfOfId());
    }

    private static void setOnBehalfOfName(AuditEvent event, User user) {
        event.setOnBehalfOfName(user.fullName());
    }

    private Mono<Void> fillFromDevices(List<AuditEvent> events) {
        List<AuditEvent> deviceEvents = events.stream()
                .filter(event -> event.getDeviceId() != null)
                .toList();
        if (deviceEvents.isEmpty()) {
            return Mono.empty();
        }
        String tenantId = deviceEvents.getFirst().getTenantId();
        Set<String> machineIds = deviceEvents.stream().map(AuditEvent::getDeviceId).collect(Collectors.toSet());
        return tryFind("devices", machineRepository.findByTenantIdAndMachineIdIn(tenantId, machineIds).collectList())
                .doOnNext(machines -> setDeviceFieldsOnEvents(deviceEvents, machines))
                .then();
    }

    private static void setDeviceFieldsOnEvents(List<AuditEvent> deviceEvents, List<Machine> machines) {
        Map<String, Machine> machineById = machines.stream()
                .collect(Collectors.toMap(Machine::getMachineId, Function.identity()));
        deviceEvents.forEach(event -> setDeviceFields(event, machineById));
    }

    private static void setDeviceFields(AuditEvent event, Map<String, Machine> machineById) {
        String machineId = event.getDeviceId();
        Machine machine = machineById.get(machineId);
        if (machine == null) {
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

    private Mono<Void> fillOrganizationNames(List<AuditEvent> events) {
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
        return tryFind("organization names", organizations)
                .doOnNext(found -> setOrganizationNames(events, found))
                .then();
    }

    private static void setOrganizationNames(List<AuditEvent> events, List<Organization> organizations) {
        Map<String, String> nameById = organizations.stream()
                .collect(Collectors.toMap(Organization::getOrganizationId, Organization::getName));
        events.forEach(event -> event.setOrganizationName(nameById.get(event.getOrganizationId())));
    }

    private Mono<Void> fillTargetTenantNames(List<AuditEvent> events) {
        return Flux.fromIterable(events)
                .filter(event -> event.getTargetType() == AuditTargetType.TENANT)
                .flatMap(this::fillTargetTenantName)
                .then();
    }

    private Mono<Tenant> fillTargetTenantName(AuditEvent event) {
        return tryFind("tenant name", tenantRepository.findById(event.getTargetId()))
                .doOnNext(tenant -> event.setTargetName(tenant.getName()));
    }

    public static <T> Mono<T> tryFind(String what, Mono<T> query) {
        return query
                .doOnError(DataAccessException.class,
                        e -> log.error("Audit lookup of the {} failed, the event is stored without it", what, e))
                .onErrorComplete(DataAccessException.class);
    }
}
