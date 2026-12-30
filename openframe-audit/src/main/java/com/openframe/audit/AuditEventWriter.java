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
import com.openframe.data.service.AuditEventProducer;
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
import static org.apache.commons.lang3.ObjectUtils.firstNonNull;

/**
 * Enriches audit entries with actor and target facts before sending them for storage.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditEventWriter {

    private final AuditEventProducer producer;
    private final UserRepository userRepository;
    private final AuditTargetRepository targetRepository;
    private final AuditTenantResolver tenantResolver;
    private final AuditTargetRegistry targets;
    private final AuditEventMapper auditEventMapper;
    private final AuditClock auditClock;
    private final Map<String, Boolean> childSavedByRunningParent = new ConcurrentHashMap<>();

    boolean write(List<AuditEntry> entries, AuditContext context, boolean loadTarget) {
        List<AuditEvent> events = buildEvents(entries, context, loadTarget);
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

    private List<AuditEvent> buildEvents(List<AuditEntry> entries, AuditContext context, boolean loadTarget) {
        LoadedTargets loaded = new LoadedTargets();
        AuditActor actor = fillActorFromRecord(context.actor(), loaded);
        AuditContext contextToUse = context.withActor(actor);
        String onBehalfOfName = findOnBehalfOfName(actor, loaded);
        String approverName = findApproverName(actor, onBehalfOfName);
        List<AuditEntry> filledEntries = fillEntries(entries, actor, loadTarget, loaded);
        loaded.preloadOrganizationsOf(filledEntries);
        return filledEntries.stream()
                .map(entry -> eventOf(entry, contextToUse, onBehalfOfName, approverName, loaded))
                .toList();
    }

    private AuditActor fillActorFromRecord(AuditActor actor, LoadedTargets loaded) {
        if (actor.id() == null) {
            return actor;
        }
        return switch (actor.type()) {
            case USER, STAFF -> findUser(actor.id()).map(user -> fillUserFields(actor, user)).orElse(actor);
            case DEVICE, END_USER -> actor.withName(findName(DEVICE, actor.id(), loaded));
            default -> actor;
        };
    }

    private Optional<User> findUser(String userId) {
        return tryFind("user", () -> userRepository.findById(userId).or(() -> findStaff(userId)));
    }

    private Optional<User> findStaff(String userId) {
        return userRepository.findByTenantIdAndId(tenantResolver.superTenantId(), userId);
    }

    private AuditActor fillUserFields(AuditActor actor, User user) {
        AuditActorType type = tenantResolver.superTenantId().equals(user.getTenantId()) ? STAFF : actor.type();
        String email = firstNonNull(actor.email(), user.getEmail());
        List<String> roles = CollectionUtils.isEmpty(actor.roles()) ? user.effectiveRoles() : actor.roles();
        return actor.withType(type).withName(user.fullName()).withEmail(email).withRoles(roles);
    }

    private static String findName(AuditTargetType type, String id, LoadedTargets loaded) {
        return tryFind("name of " + type + " " + id, () -> loaded.load(type, id).map(LoadedTarget::name)).orElse(null);
    }

    private String findOnBehalfOfName(AuditActor actor, LoadedTargets loaded) {
        if (actor.onBehalfOfId() == null) {
            return null;
        }
        return actor.type() == FAE
                ? findName(DEVICE, actor.onBehalfOfId(), loaded)
                : findUser(actor.onBehalfOfId()).map(User::fullName).orElse(null);
    }

    private String findApproverName(AuditActor actor, String onBehalfOfName) {
        String approverId = actor.approverId();
        if (approverId == null) {
            return null;
        }
        return approverId.equals(actor.onBehalfOfId())
                ? onBehalfOfName
                : findUser(approverId).map(User::fullName).orElse(null);
    }

    private List<AuditEntry> fillEntries(List<AuditEntry> entries, AuditActor actor, boolean loadTarget,
                                         LoadedTargets loaded) {
        List<AuditEntry> entriesWithIds = entries.stream().map(this::fillTargetId).toList();
        List<AuditEntry> entriesWithTargets = loadTarget ? fillFromTargets(entriesWithIds, loaded) : entriesWithIds;
        List<AuditEntry> entriesWithDevices = entriesWithTargets.stream()
                .map(entry -> fillDeviceFromActor(entry, actor))
                .toList();
        return fillOrganizationsFromDevices(entriesWithDevices, loaded);
    }

    private AuditEntry fillTargetId(AuditEntry entry) {
        String targetId = targetIdOf(entry.targetTypeOrDefault(), entry.getTargetId());
        return entry.toBuilder()
                .targetId(targetId)
                .build();
    }

    private static List<AuditEntry> fillFromTargets(List<AuditEntry> entries, LoadedTargets loaded) {
        loaded.preloadTargetsOf(entries);
        return entries.stream().map(entry -> fillFromTarget(entry, loaded)).toList();
    }

    /**
     * Stores the records fetched from the database during one {@code write} call. For each audit event these are
     * its target (a ticket, a script), its device and customer. Each record is fetched only once.
     */
    private class LoadedTargets {

        private final Map<String, Optional<LoadedTarget>> targetByKey = new HashMap<>();

        private void preloadTargetsOf(List<AuditEntry> entries) {
            entries.stream()
                    .collect(Collectors.groupingBy(AuditEntry::targetTypeOrDefault))
                    .forEach((type, entriesOfType) -> preloadByIds(type, entriesOfType, AuditEntry::getTargetId));
        }

        private void preloadDevicesOf(List<AuditEntry> entries) {
            preloadByIds(DEVICE, entries, AuditEntry::getDeviceId);
        }

        private void preloadOrganizationsOf(List<AuditEntry> entries) {
            preloadByIds(ORGANIZATION, entries, AuditEntry::getOrganizationId);
        }

        private void preloadByIds(AuditTargetType type, List<AuditEntry> entries,
                                  Function<AuditEntry, String> idInEntry) {
            Set<String> ids = entries.stream()
                    .map(idInEntry)
                    .filter(Objects::nonNull)
                    .filter(id -> !targetByKey.containsKey(keyOf(type, id)))
                    .collect(Collectors.toSet());
            if (ids.size() < 2) {
                return;
            }
            Map<String, LoadedTarget> found =
                    tryFind(type + " records", () -> Optional.of(targetRepository.loadAll(type, ids))).orElse(Map.of());
            ids.forEach(id -> targetByKey.put(keyOf(type, id), Optional.ofNullable(found.get(id))));
        }

        private static String keyOf(AuditTargetType type, String id) {
            return type + ":" + id;
        }

        private Optional<LoadedTarget> load(AuditTargetType type, String id) {
            return targetByKey.computeIfAbsent(keyOf(type, id), _ -> targetRepository.load(targets.find(type), id));
        }
    }

    private static AuditEntry fillFromTarget(AuditEntry entry, LoadedTargets loaded) {
        boolean complete = entry.getTargetName() != null && entry.getOrganizationId() != null && entry.getDeviceId() != null;
        if (complete || entry.getTargetId() == null) {
            return entry;
        }
        return tryFind("target of " + entry.getAction().getName(),
                () -> loaded.load(entry.targetTypeOrDefault(), entry.getTargetId())
                        .map(target -> fillMissingFields(entry, target)))
                .orElse(entry);
    }

    private static AuditEntry fillMissingFields(AuditEntry entry, LoadedTarget target) {
        return entry.toBuilder()
                .targetName(firstNonNull(entry.getTargetName(), target.name()))
                .organizationId(firstNonNull(entry.getOrganizationId(), target.organizationId()))
                .deviceId(firstNonNull(entry.getDeviceId(), target.deviceId()))
                .targetTenantId(target.tenantId())
                .build();
    }

    private static AuditEntry fillDeviceFromActor(AuditEntry entry, AuditActor actor) {
        if (!actor.isOnDevice() || entry.getDeviceId() != null) {
            return entry;
        }
        return entry.toBuilder()
                .deviceId(actor.id())
                .build();
    }

    private static List<AuditEntry> fillOrganizationsFromDevices(List<AuditEntry> entries, LoadedTargets loaded) {
        loaded.preloadDevicesOf(entries);
        return entries.stream().map(entry -> fillOrganizationFromDevice(entry, loaded)).toList();
    }

    private static AuditEntry fillOrganizationFromDevice(AuditEntry entry, LoadedTargets loaded) {
        String deviceId = entry.getDeviceId();
        if (entry.getOrganizationId() != null || deviceId == null) {
            return entry;
        }
        return tryFind("customer of device " + deviceId,
                () -> loaded.load(DEVICE, deviceId).map(LoadedTarget::organizationId))
                .map(organizationId -> withOrganization(entry, organizationId))
                .orElse(entry);
    }

    private static AuditEntry withOrganization(AuditEntry entry, String organizationId) {
        return entry.toBuilder()
                .organizationId(organizationId)
                .build();
    }

    private AuditEvent eventOf(AuditEntry entry, AuditContext context, String onBehalfOfName, String approverName,
                               LoadedTargets loaded) {
        AuditActor actor = context.actor();
        String tenantId = tenantResolver.tenantFor(actor, entry.getTenantId());
        AuditEntry entryToUse = withoutFieldsOfAnotherTenant(withSecretIdHashed(entry), tenantId);
        String organizationId = entryToUse.getOrganizationId();
        AuditEventMappingContext mappingContext = AuditEventMappingContext.builder()
                .requestInfo(context.requestInfo())
                .tenantId(tenantId)
                .parentEventId(context.parentEventId())
                .rootEventId(context.rootEventId())
                .occurredAt(Objects.requireNonNullElse(entry.getOccurredAt(), auditClock.now()))
                .onBehalfOfName(onBehalfOfName)
                .approverName(approverName)
                .organizationName(findCustomerOrDeviceName(entryToUse, ORGANIZATION, organizationId, loaded))
                .deviceName(findCustomerOrDeviceName(entryToUse, DEVICE, entryToUse.getDeviceId(), loaded))
                .build();
        return auditEventMapper.toEvent(entryToUse, actor, mappingContext);
    }

    private AuditEntry withSecretIdHashed(AuditEntry entry) {
        String targetId = entry.getTargetId();
        boolean secretId = targetId != null
                && targets.find(entry.targetTypeOrDefault()).stream().anyMatch(AuditTarget::secretId);
        if (!secretId) {
            return entry;
        }
        return entry.toBuilder()
                .targetId(Sha256.hex(targetId))
                .build();
    }

    private AuditEntry withoutFieldsOfAnotherTenant(AuditEntry entry, String tenantId) {
        if (tenantResolver.belongsToTenant(entry.getTargetTenantId(), tenantId)) {
            return entry;
        }
        log.warn("Audit target {} of {} belongs to another tenant, the event is stored without its name, customer, "
                + "device and changes", entry.getTargetId(), entry.getAction().getName());
        return entry.toBuilder()
                .targetName(null)
                .organizationId(null)
                .deviceId(null)
                .changes(null)
                .build();
    }

    private static String findCustomerOrDeviceName(AuditEntry entry, AuditTargetType type, String id,
                                                   LoadedTargets loaded) {
        if (id == null) {
            return null;
        }
        boolean targetIsThisCustomerOrDevice = entry.targetTypeOrDefault() == type && id.equals(entry.getTargetId());
        return targetIsThisCustomerOrDevice && entry.getTargetName() != null
                ? entry.getTargetName()
                : findName(type, id, loaded);
    }
}
