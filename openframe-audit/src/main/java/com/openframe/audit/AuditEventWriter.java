package com.openframe.audit;

import com.openframe.audit.targets.AuditTarget;
import com.openframe.audit.targets.AuditTargetRegistry;
import com.openframe.audit.targets.AuditTargetRepository;
import com.openframe.audit.targets.LoadedTarget;
import com.openframe.core.util.Sha256;
import com.openframe.data.document.audit.AuditActorType;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.user.User;
import com.openframe.data.mapper.AuditEventMapper;
import com.openframe.data.mapper.AuditEventMapper.AuditEventMappingContext;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.AuditTenantResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditActorType.FAE;
import static com.openframe.data.document.audit.AuditActorType.STAFF;
import static com.openframe.data.document.audit.AuditTargetType.DEVICE;
import static com.openframe.data.document.audit.AuditTargetType.ORGANIZATION;
import static com.openframe.data.document.user.UserStatus.SELF_DELETED;
import static org.apache.commons.lang3.ObjectUtils.firstNonNull;

/**
 * Enriches audit entries with actor and target facts before sending them for storage.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditEventWriter {

    private final AuditKafkaProducer producer;
    private final UserRepository userRepository;
    private final AuditTargetRepository targetRepository;
    private final AuditTenantResolver tenantResolver;
    private final AuditTargetRegistry targets;
    private final AuditEventMapper auditEventMapper;
    private final AuditClock auditClock;
    private final Map<String, Boolean> childSavedByRunningParent = new ConcurrentHashMap<>();

    boolean write(List<AuditEntry> entries, AuditContext context, boolean loadTarget) {
        TargetReads reads = new TargetReads();
        AuditActor filledActor = fillActorFromRecord(context.actor(), reads);
        AuditActor actor = withApproverName(filledActor, reads);
        AuditContext contextToUse = context.withActor(actor);
        String onBehalfOfName = onBehalfOfNameOf(actor, reads);
        List<AuditEntry> entriesWithIds = entries.stream().map(this::withTargetId).toList();
        List<AuditEntry> entriesWithTargets = loadTarget ? fillFromTargets(entriesWithIds, reads) : entriesWithIds;
        List<AuditEntry> entriesWithDevices = entriesWithTargets.stream()
                .map(entry -> withDeviceOfActor(entry, actor))
                .toList();
        List<AuditEntry> filledEntries = fillFromDevices(entriesWithDevices, reads);
        reads.loadOrganizationsOf(filledEntries);
        List<AuditEvent> events = filledEntries.stream()
                .map(entry -> eventOf(entry, contextToUse, onBehalfOfName, reads))
                .toList();
        boolean stored = true;
        for (AuditEvent event : events) {
            stored &= producer.send(event);
        }
        String parentEventId = context.parentEventId();
        if (stored && parentEventId != null) {
            childSavedByRunningParent.replace(parentEventId, Boolean.TRUE);
        }
        return stored;
    }

    void trackChildrenOf(String eventId) {
        childSavedByRunningParent.put(eventId, Boolean.FALSE);
    }

    boolean hasChildren(String eventId) {
        return Boolean.TRUE.equals(childSavedByRunningParent.get(eventId));
    }

    boolean stopTrackingChildrenOf(String eventId) {
        return Boolean.TRUE.equals(childSavedByRunningParent.remove(eventId));
    }

    String targetIdOf(AuditTargetType targetType, String targetId) {
        if (targetId != null) {
            return targetId;
        }
        boolean keyedByTenant = targetType == AuditTargetType.TENANT
                || targets.find(targetType).stream().anyMatch(AuditTarget::keyedByTenant);
        return keyedByTenant ? tenantResolver.isolatedTenantId() : null;
    }

    static <T> Optional<T> tryFind(String what, Supplier<Optional<T>> query) {
        try {
            return query.get();
        } catch (RuntimeException e) {
            log.error("Audit lookup of the {} failed, the event is stored without it", what, e);
            return Optional.empty();
        }
    }

    private AuditActor fillActorFromRecord(AuditActor actor, TargetReads reads) {
        if (actor.id() == null) {
            return actor;
        }
        return switch (actor.type()) {
            case USER, STAFF -> userOf(actor.id()).map(user -> withUserFields(actor, user)).orElse(actor);
            case DEVICE, END_USER -> actor.withName(nameOf(DEVICE, actor.id(), reads));
            default -> actor;
        };
    }

    private Optional<User> userOf(String userId) {
        return tryFind("user", () -> userRepository.findById(userId)
                .or(() -> userRepository.findByTenantIdAndId(tenantResolver.superTenantId(), userId)));
    }

    private AuditActor withUserFields(AuditActor actor, User user) {
        AuditActorType type = tenantResolver.superTenantId().equals(user.getTenantId()) ? STAFF : actor.type();
        String email = user.getStatus() == SELF_DELETED ? null : firstNonNull(actor.email(), user.getEmail());
        List<String> roles = CollectionUtils.isEmpty(actor.roles()) ? user.heldRoles() : actor.roles();
        return actor.withType(type).withName(user.fullName()).withEmail(email).withRoles(roles);
    }

    private static String nameOf(AuditTargetType type, String id, TargetReads reads) {
        return tryFind("name of " + type + " " + id, () -> reads.load(type, id).map(LoadedTarget::name)).orElse(null);
    }

    private AuditActor withApproverName(AuditActor actor, TargetReads reads) {
        return actor.approver() == null
                ? actor
                : actor.withApprover(fillActorFromRecord(actor.approver(), reads));
    }

    private String onBehalfOfNameOf(AuditActor actor, TargetReads reads) {
        if (actor.onBehalfOfId() == null) {
            return null;
        }
        return actor.type() == FAE
                ? nameOf(DEVICE, actor.onBehalfOfId(), reads)
                : userOf(actor.onBehalfOfId()).map(User::fullName).orElse(null);
    }

    private AuditEntry withTargetId(AuditEntry entry) {
        String targetId = targetIdOf(entry.targetTypeOrDefault(), entry.getTargetId());
        return entry.toBuilder().targetId(targetId).build();
    }

    private static List<AuditEntry> fillFromTargets(List<AuditEntry> entries, TargetReads reads) {
        reads.loadTargetsOf(entries);
        return entries.stream().map(entry -> withTargetFields(entry, reads)).toList();
    }

    private class TargetReads {

        private final Map<String, Optional<LoadedTarget>> loadedTargets = new HashMap<>();

        private void loadTargetsOf(List<AuditEntry> entries) {
            entries.stream()
                    .collect(Collectors.groupingBy(AuditEntry::targetTypeOrDefault))
                    .forEach((type, entriesOfType) -> loadByIds(type, entriesOfType, AuditEntry::getTargetId));
        }

        private void loadDevicesOf(List<AuditEntry> entries) {
            loadByIds(DEVICE, entries, AuditEntry::getDeviceId);
        }

        private void loadOrganizationsOf(List<AuditEntry> entries) {
            loadByIds(ORGANIZATION, entries, AuditEntry::getOrganizationId);
        }

        private void loadByIds(AuditTargetType type, List<AuditEntry> entries, Function<AuditEntry, String> idInEntry) {
            Set<String> ids = entries.stream()
                    .map(idInEntry)
                    .filter(Objects::nonNull)
                    .filter(id -> !loadedTargets.containsKey(keyOf(type, id)))
                    .collect(Collectors.toSet());
            if (ids.size() < 2) {
                return;
            }
            Map<String, LoadedTarget> found =
                    tryFind(type + " records", () -> Optional.of(targetRepository.loadAll(type, ids))).orElse(Map.of());
            ids.forEach(id -> loadedTargets.put(keyOf(type, id), Optional.ofNullable(found.get(id))));
        }

        private static String keyOf(AuditTargetType type, String id) {
            return type + ":" + id;
        }

        private Optional<LoadedTarget> load(AuditTargetType type, String id) {
            return loadedTargets.computeIfAbsent(keyOf(type, id), _ -> targetRepository.load(targets.find(type), id));
        }
    }

    private static AuditEntry withTargetFields(AuditEntry entry, TargetReads reads) {
        boolean complete = entry.getTargetName() != null && entry.getOrganizationId() != null && entry.getDeviceId() != null;
        if (complete || entry.getTargetId() == null) {
            return entry;
        }
        return tryFind("target of " + entry.getAction().getName(),
                () -> reads.load(entry.targetTypeOrDefault(), entry.getTargetId()).map(target -> withFieldsOf(target, entry)))
                .orElse(entry);
    }

    private static AuditEntry withFieldsOf(LoadedTarget target, AuditEntry entry) {
        return entry.toBuilder()
                .targetName(firstNonNull(entry.getTargetName(), target.name()))
                .organizationId(firstNonNull(entry.getOrganizationId(), target.organizationId()))
                .deviceId(firstNonNull(entry.getDeviceId(), target.deviceId()))
                .targetTenantId(target.tenantId())
                .build();
    }

    private static AuditEntry withDeviceOfActor(AuditEntry entry, AuditActor actor) {
        boolean deviceMissing = actor.isOnDevice() && entry.getDeviceId() == null;
        return deviceMissing ? entry.toBuilder().deviceId(actor.id()).build() : entry;
    }

    private static List<AuditEntry> fillFromDevices(List<AuditEntry> entries, TargetReads reads) {
        reads.loadDevicesOf(entries);
        return entries.stream().map(entry -> withOrganizationOfDevice(entry, reads)).toList();
    }

    private static AuditEntry withOrganizationOfDevice(AuditEntry entry, TargetReads reads) {
        String deviceId = entry.getDeviceId();
        if (entry.getOrganizationId() != null || deviceId == null) {
            return entry;
        }
        return tryFind("customer of device " + deviceId,
                () -> reads.load(DEVICE, deviceId).map(LoadedTarget::organizationId))
                .map(organizationId -> entry.toBuilder().organizationId(organizationId).build())
                .orElse(entry);
    }

    private AuditEvent eventOf(AuditEntry entry, AuditContext context, String onBehalfOfName, TargetReads reads) {
        AuditActor actor = context.actor();
        String tenantId = tenantResolver.tenantFor(actor, entry.getTenantId());
        AuditEntry entryToUse = withoutFieldsOfAnotherTenant(withSecretIdHashed(entry), tenantId);
        AuditEventMappingContext mappingContext = AuditEventMappingContext.builder()
                .requestInfo(context.requestInfo())
                .tenantId(tenantId)
                .parentEventId(context.parentEventId())
                .rootEventId(context.rootEventId())
                .occurredAt(Objects.requireNonNullElse(entry.getOccurredAt(), auditClock.now()))
                .onBehalfOfName(onBehalfOfName)
                .organizationName(customerOrDeviceName(entryToUse, ORGANIZATION, entryToUse.getOrganizationId(), reads))
                .deviceName(customerOrDeviceName(entryToUse, DEVICE, entryToUse.getDeviceId(), reads))
                .build();
        return auditEventMapper.toEvent(entryToUse, actor, mappingContext);
    }

    private AuditEntry withSecretIdHashed(AuditEntry entry) {
        String targetId = entry.getTargetId();
        boolean secretId = targetId != null
                && targets.find(entry.targetTypeOrDefault()).stream().anyMatch(AuditTarget::secretId);
        return secretId ? entry.toBuilder().targetId(Sha256.hex(targetId)).build() : entry;
    }

    private AuditEntry withoutFieldsOfAnotherTenant(AuditEntry entry, String tenantId) {
        if (tenantResolver.belongsToTenant(entry.getTargetTenantId(), tenantId)) {
            return entry;
        }
        log.warn("Audit target {} of {} belongs to another tenant, the event is stored without its name, customer, "
                + "device and changes", entry.getTargetId(), entry.getAction().getName());
        return entry.toBuilder().targetName(null).organizationId(null).deviceId(null).changes(null).build();
    }

    private static String customerOrDeviceName(AuditEntry entry, AuditTargetType type, String id, TargetReads reads) {
        if (id == null) {
            return null;
        }
        boolean targetIsThisCustomerOrDevice = entry.targetTypeOrDefault() == type && id.equals(entry.getTargetId());
        return targetIsThisCustomerOrDevice && entry.getTargetName() != null
                ? entry.getTargetName()
                : nameOf(type, id, reads);
    }
}
