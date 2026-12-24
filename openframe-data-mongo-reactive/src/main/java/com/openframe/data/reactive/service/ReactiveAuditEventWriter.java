package com.openframe.data.reactive.service;

import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.mapper.AuditEventMapper;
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
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.util.context.ContextView;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditActorType.DEVICE;
import static com.openframe.data.document.audit.AuditActorType.FAE;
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

    public Mono<Void> writeAll(List<AuditEntry> entries, Mono<AuditCaller> caller) {
        entries.forEach(AuditEntry::requireOutcome);
        if (!enabled) {
            return Mono.empty();
        }
        Mono<Void> saved = caller.flatMap(this::withTenantOfDevice)
                .flatMap(known -> save(entries, known))
                .onErrorResume(e -> notRecorded(entries.getFirst(), e));
        return outsideRequest(saved);
    }

    public Mono<Void> writeOnce(AuditEntry entry, Mono<AuditCaller> caller, String key) {
        entry.requireOutcome();
        if (!enabled) {
            return Mono.empty();
        }
        Mono<Void> saved = caller.flatMap(this::withTenantOfDevice)
                .flatMap(known -> saveOnce(entry, known, key))
                .onErrorResume(e -> notRecorded(entry, e));
        return outsideRequest(saved);
    }

    private Mono<AuditCaller> withTenantOfDevice(AuditCaller caller) {
        AuditActor actor = caller.actor();
        if (!isDevice(actor) || StringUtils.hasText(actor.tokenTenantId())) {
            return Mono.just(caller);
        }
        return tryFind("tenant of the device", machineRepository.findByMachineId(actor.id()))
                .mapNotNull(Machine::getTenantId)
                .map(tenantId -> caller.withActor(actor.withTokenTenantId(tenantId)))
                .defaultIfEmpty(caller);
    }

    private static boolean isDevice(AuditActor actor) {
        return actor.type() == DEVICE && actor.id() != null;
    }

    public static <T> Mono<T> outsideRequest(Mono<T> work) {
        return Mono.deferContextual(requestContext -> startOutsideRequest(work, requestContext));
    }

    private static <T> Mono<T> startOutsideRequest(Mono<T> work, ContextView requestContext) {
        Mono<T> started = work.contextWrite(requestContext).cache();
        started.subscribe();
        return started;
    }

    private Mono<Void> saveOnce(AuditEntry entry, AuditCaller caller, String key) {
        return isFirstEventInWindow(entry, caller, key)
                .flatMap(first -> first ? save(List.of(entry), caller) : Mono.empty());
    }

    private Mono<Boolean> isFirstEventInWindow(AuditEntry entry, AuditCaller caller, String key) {
        String windowKey = String.join(":", entry.getAction().getName(), entry.getOutcome().name(), key,
                caller.actor().identity());
        String tenantId = tenantOf(entry, caller);
        return Mono.defer(() -> auditWindowRepository.claim(windowKey, ONCE_WINDOW, tenantId))
                .onErrorResume(ReactiveAuditEventWriter::firstWhenLookupFailed);
    }

    private static Mono<Boolean> firstWhenLookupFailed(Throwable failure) {
        log.error("Audit dedupe lookup failed, the event is recorded", failure);
        return Mono.just(true);
    }

    private Mono<Void> save(List<AuditEntry> entries, AuditCaller caller) {
        AuditActor actor = caller.actor();
        List<AuditEvent> events = entries.stream()
                .map(entry -> eventOf(entry, caller))
                .toList();
        Mono<NameWithTenant> actorName = nameOf(actor)
                .doOnNext(named -> setNameOnEvents(events, named, AuditEvent::setActorName));
        Mono<NameWithTenant> onBehalfOfName = onBehalfOfNameOf(actor)
                .doOnNext(named -> setNameOnEvents(events, named, AuditEvent::setOnBehalfOfName));
        return Mono.when(actorName, onBehalfOfName, fillFromDevices(events), nameTargetTenants(events))
                .then(Mono.defer(() -> send(events)));
    }

    private AuditEvent eventOf(AuditEntry entry, AuditCaller caller) {
        Instant occurredAt = Objects.requireNonNullElseGet(entry.getOccurredAt(), auditClock::now);
        AuditActor actor = caller.actor();
        AuditEvent event = auditEventMapper.toEvent(entry, actor, caller.requestInfo(), tenantOf(entry, caller),
                null, null, occurredAt);
        if (isDevice(actor) && event.getDeviceId() == null) {
            event.setDeviceId(actor.id());
        }
        return event;
    }

    private void setNameOnEvents(List<AuditEvent> events, NameWithTenant named,
                                 BiConsumer<AuditEvent, String> setName) {
        events.stream()
                .filter(event -> named.tenantId() == null || named.tenantId().equals(event.getTenantId())
                        || named.tenantId().equals(tenantResolver.superTenantId()))
                .forEach(event -> setName.accept(event, named.name()));
    }

    private record NameWithTenant(String name, String tenantId) {
    }

    private String tenantOf(AuditEntry entry, AuditCaller caller) {
        return caller.actor().tenantFor(entry.getTenantId(), tenantResolver.superTenantId(), caller::servedTenantId);
    }

    private Mono<NameWithTenant> nameOf(AuditActor actor) {
        if (actor.name() != null) {
            return Mono.just(new NameWithTenant(actor.name(), null));
        }
        if (actor.id() == null) {
            return Mono.empty();
        }
        return switch (actor.type()) {
            case USER, STAFF -> userNameOf(actor.id());
            case DEVICE, END_USER -> deviceNameOf(actor.id());
            default -> Mono.empty();
        };
    }

    private Mono<NameWithTenant> onBehalfOfNameOf(AuditActor actor) {
        if (actor.onBehalfOfId() == null) {
            return Mono.empty();
        }
        return actor.type() == FAE ? deviceNameOf(actor.onBehalfOfId()) : userNameOf(actor.onBehalfOfId());
    }

    private Mono<NameWithTenant> userNameOf(String userId) {
        return tryFind("user name", userRepository.findById(userId))
                .map(user -> new NameWithTenant(user.fullName(), user.getTenantId()));
    }

    private Mono<NameWithTenant> deviceNameOf(String machineId) {
        return tryFind("device name", machineRepository.findByMachineId(machineId))
                .map(machine -> new NameWithTenant(machine.deviceName(), machine.getTenantId()));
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
                .doOnNext(machines -> setDeviceFields(deviceEvents, machines))
                .then(Mono.defer(() -> nameOrganizations(deviceEvents, tenantId)));
    }

    private static void setDeviceFields(List<AuditEvent> deviceEvents, List<Machine> machines) {
        Map<String, Machine> machineById = machines.stream()
                .collect(Collectors.toMap(Machine::getMachineId, Function.identity(), (first, _) -> first));
        deviceEvents.stream()
                .filter(event -> machineById.containsKey(event.getDeviceId()))
                .forEach(event -> setDeviceFields(event, machineById.get(event.getDeviceId())));
    }

    private static void setDeviceFields(AuditEvent event, Machine machine) {
        if (event.getDeviceName() == null) {
            event.setDeviceName(machine.deviceName());
        }
        if (event.getOrganizationId() == null) {
            event.setOrganizationId(machine.getOrganizationId());
        }
        boolean targetIsThisDevice = event.getTargetType() == AuditTargetType.DEVICE
                && event.getDeviceId().equals(event.getTargetId());
        if (targetIsThisDevice && event.getTargetName() == null) {
            event.setTargetName(machine.deviceName());
        }
    }

    private Mono<Void> nameOrganizations(List<AuditEvent> deviceEvents, String tenantId) {
        List<AuditEvent> unnamed = deviceEvents.stream()
                .filter(event -> event.getOrganizationId() != null && event.getOrganizationName() == null)
                .toList();
        if (unnamed.isEmpty()) {
            return Mono.empty();
        }
        Set<String> organizationIds = unnamed.stream().map(AuditEvent::getOrganizationId).collect(Collectors.toSet());
        Mono<List<Organization>> organizations = organizationRepository
                .findByTenantIdAndOrganizationIdIn(tenantId, organizationIds)
                .collectList();
        return tryFind("organization names", organizations)
                .doOnNext(found -> setOrganizationNames(unnamed, found))
                .then();
    }

    private static void setOrganizationNames(List<AuditEvent> events, List<Organization> organizations) {
        Map<String, Organization> organizationById = organizations.stream()
                .collect(Collectors.toMap(Organization::getOrganizationId, Function.identity()));
        events.stream()
                .filter(event -> organizationById.containsKey(event.getOrganizationId()))
                .forEach(event -> event.setOrganizationName(
                        organizationById.get(event.getOrganizationId()).getName()));
    }

    private Mono<Void> nameTargetTenants(List<AuditEvent> events) {
        return Flux.fromIterable(events)
                .filter(event -> event.getTargetType() == AuditTargetType.TENANT && event.getTargetId() != null
                        && event.getTargetName() == null)
                .flatMap(this::nameTargetTenant)
                .then();
    }

    private Mono<Tenant> nameTargetTenant(AuditEvent event) {
        return tryFind("tenant name", tenantRepository.findById(event.getTargetId()))
                .doOnNext(tenant -> event.setTargetName(tenant.getName()));
    }

    private Mono<Void> send(List<AuditEvent> events) {
        return Mono.<Void>deferContextual(requestContext -> Mono.fromRunnable(
                        () -> events.forEach(event -> producer.send(event, requestContext))))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private static Mono<Void> notRecorded(AuditEntry entry, Throwable e) {
        log.error("Audit event not recorded for {}", entry.getAction().getName(), e);
        return Mono.empty();
    }

    public static <T> Mono<T> tryFind(String what, Mono<T> query) {
        return query.onErrorResume(DataAccessException.class, e -> {
            log.error("Audit lookup of the {} failed, the event is stored without it", what, e);
            return Mono.empty();
        });
    }
}
