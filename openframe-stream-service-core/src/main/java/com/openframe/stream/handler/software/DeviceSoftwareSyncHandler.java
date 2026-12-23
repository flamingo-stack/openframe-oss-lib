package com.openframe.stream.handler.software;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.openframe.data.document.rmm.software.DeviceSoftware;
import com.openframe.data.model.enums.Destination;
import com.openframe.data.model.enums.EventHandlerType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.software.DeviceSoftwareRepository;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;
import com.openframe.stream.handler.MessageHandler;
import com.openframe.stream.handler.software.FleetHostResolver.FleetHostRef;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.openframe.stream.handler.software.FleetRowFields.differsOnlyIn;
import static com.openframe.stream.handler.software.FleetRowFields.isDelete;
import static com.openframe.stream.handler.software.FleetRowFields.isSnapshotRead;
import static com.openframe.stream.handler.software.FleetRowFields.isUpdate;
import static com.openframe.stream.handler.software.FleetRowFields.longOrNull;
import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * Saves a host's software to {@code device_software} when Fleet's CDC reports a change of it. The event only says which
 * host changed: the list itself is read from Fleet. Nothing else is written here, so the {@code software} and
 * {@code vulnerabilities} summaries are not refreshed by these events.
 */
@Component
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class DeviceSoftwareSyncHandler implements MessageHandler<DeserializedDebeziumMessage, IntegratedToolEnrichedData> {

    static final String NO_COMMIT = "0";

    // Fleet rewrites these on every check-in, the software itself is the same
    private static final Set<String> UNTRACKED_COLUMNS = Set.of("last_opened_at", "updated_at");
    private static final long CAPACITY = 100_000;

    private final FleetHostResolver fleetHostResolver;
    private final MachineFleetMembership machineFleetMembership;
    private final FleetHostSoftwareCache fleetHostSoftwareCache;
    private final DeviceSoftwareRepository deviceSoftwareRepository;
    private final MachineRepository machineRepository;
    @Value("${openframe.fleet.software-cdc.skipped-hosts}")
    private final Set<Long> skippedHosts;

    // one Fleet commit is an event per row: the host is synced on the first of them
    private final Cache<HostCommit, Boolean> syncedCommits = recent(Duration.ofHours(1));
    private final Cache<Long, Boolean> snapshotSyncedHosts = recent(Duration.ofHours(24));
    // an event without a real change still syncs a host this old: new CVEs of unchanged software arrive only this way
    private final Cache<Long, Boolean> syncedHosts = recent(Duration.ofHours(6));
    private final Cache<Long, Boolean> unresolvedHosts = recent(Duration.ofMinutes(5));

    @Override
    public EventHandlerType getType() {
        return EventHandlerType.COMMON_TYPE;
    }

    @Override
    public Destination getDestination() {
        return Destination.MONGO_DEVICE_SOFTWARE;
    }

    @Override
    public void handle(DeserializedDebeziumMessage message, IntegratedToolEnrichedData extraParams) {
        DebeziumMessage.Payload<JsonNode> payload = message.getPayload();
        Long hostId = hostIdOf(payload);
        if (hostId == null || skippedHosts.contains(hostId)) {
            return;
        }
        boolean snapshot = isSnapshotRead(payload.getOperation());
        boolean noRealChange = onlyUntrackedColumnsChanged(payload);
        HostCommit commit = new HostCommit(hostId, commitOf(payload));
        if (isSynced(commit, snapshot, noRealChange)) {
            return;
        }
        String fleetHostId = String.valueOf(hostId);
        if (!fleetHostResolver.isResolvable(fleetHostId)) {
            if (snapshot || noRealChange) {
                unresolvedHosts.put(hostId, Boolean.TRUE);
            }
            log.debug("[software-cdc] Fleet host {} is not connected to a machine, skipping", hostId);
            return;
        }
        FleetHostRef host = fleetHostResolver.resolve(fleetHostId);
        if (machineFleetMembership.isInFleet(host)) {
            save(host, commit);
        } else {
            log.debug("[software-cdc] machine {} of Fleet host {} is out of the fleet, skipping", host.machineId(), hostId);
        }
        markSynced(commit, snapshot);
    }

    private boolean isSynced(HostCommit commit, boolean snapshot, boolean noRealChange) {
        Long hostId = commit.hostId();
        if ((snapshot || noRealChange) && isKnown(unresolvedHosts, hostId)) {
            return true;
        }
        if (snapshot) {
            return isKnown(snapshotSyncedHosts, hostId);
        }
        return noRealChange && isKnown(syncedHosts, hostId) || isKnown(syncedCommits, commit);
    }

    // only after the save: a failed one is redelivered and must run again
    private void markSynced(HostCommit commit, boolean snapshot) {
        syncedHosts.put(commit.hostId(), Boolean.TRUE);
        if (snapshot) {
            snapshotSyncedHosts.put(commit.hostId(), Boolean.TRUE);
        } else if (!NO_COMMIT.equals(commit.commit())) {
            syncedCommits.put(commit, Boolean.TRUE);
        }
    }

    private void save(FleetHostRef host, HostCommit commit) {
        String tenantId = host.tenantId();
        String machineId = host.machineId();
        FleetHostSoftware reported = fleetHostSoftwareCache.hostSoftware(tenantId, commit.hostId(), commit.commit());
        Map<Long, DeviceSoftware> storedByTitle = new HashMap<>();
        deviceSoftwareRepository.findByTenantIdAndMachineId(tenantId, machineId)
                .forEach(row -> storedByTitle.put(row.getSoftwareTitleId(), row));
        String organizationId = machineRepository.findCurrentOrganizationIds(tenantId, List.of(machineId)).get(machineId);

        List<DeviceSoftware> changed = new ArrayList<>();
        for (HostSoftwareTitle title : reported.titles()) {
            DeviceSoftware row = DeviceSoftwareRowMapper.toRow(host, title);
            DeviceSoftware stored = storedByTitle.remove(title.getId());
            if (isChanged(row, stored, organizationId)) {
                changed.add(row);
            }
        }
        if (!changed.isEmpty()) {
            deviceSoftwareRepository.upsertByTitle(changed);
        }
        // an incomplete answer does not prove that a title it left out is gone
        if (reported.complete() && !storedByTitle.isEmpty()) {
            List<String> removedIds = storedByTitle.values().stream().map(DeviceSoftware::getId).toList();
            deviceSoftwareRepository.deleteAllById(removedIds);
        }
    }

    /** Completes the row with what Fleet does not know, and tells whether it differs from the stored one. */
    private static boolean isChanged(DeviceSoftware row, DeviceSoftware stored, String organizationId) {
        if (stored != null) {
            row.setId(stored.getId());
            row.setOrganizationId(stored.getOrganizationId());
            row.setUpdatedAt(stored.getUpdatedAt());
        }
        boolean softwareChanged = !row.equals(stored);
        // the inventory follows the device to its current customer; a device without one keeps the stored customer
        boolean moved = organizationId != null && !organizationId.equals(row.getOrganizationId());
        if (moved) {
            row.setOrganizationId(organizationId);
        }
        if (softwareChanged) {
            row.setUpdatedAt(Instant.now());
        }
        return softwareChanged || moved;
    }

    private static Long hostIdOf(DebeziumMessage.Payload<JsonNode> payload) {
        if (payload == null) {
            return null;
        }
        JsonNode row = isDelete(payload.getOperation()) ? payload.getBefore() : payload.getAfter();
        return row == null ? null : longOrNull(row, "host_id");
    }

    private static boolean onlyUntrackedColumnsChanged(DebeziumMessage.Payload<JsonNode> payload) {
        return isUpdate(payload.getOperation())
                && differsOnlyIn(payload.getBefore(), payload.getAfter(), UNTRACKED_COLUMNS);
    }

    private static String commitOf(DebeziumMessage.Payload<JsonNode> payload) {
        DebeziumMessage.Payload.Source source = payload.getSource();
        if (source != null && !isBlank(source.getGtid())) {
            return source.getGtid();
        }
        if (source != null && source.getTimestamp() != null) {
            return String.valueOf(source.getTimestamp());
        }
        Long emitted = payload.getTimestamp();
        return emitted == null ? NO_COMMIT : String.valueOf(emitted);
    }

    private static <K> Cache<K, Boolean> recent(Duration window) {
        return Caffeine.newBuilder().expireAfterWrite(window).maximumSize(CAPACITY).build();
    }

    private static <K> boolean isKnown(Cache<K, Boolean> cache, K key) {
        return cache.getIfPresent(key) != null;
    }

    private record HostCommit(long hostId, String commit) {
    }
}
