package com.openframe.stream.service.software;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.openframe.data.document.rmm.software.DeviceSoftware;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.software.DeviceSoftwareRepository;
import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;
import com.openframe.stream.handler.software.FleetHostResolver;
import com.openframe.stream.handler.software.FleetHostResolver.FleetHostRef;
import com.openframe.stream.handler.software.FleetHostSoftware;
import com.openframe.stream.handler.software.FleetHostSoftwareCache;
import com.openframe.stream.handler.software.MachineFleetMembership;
import com.openframe.stream.model.fleet.FleetHostSoftwareEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class DeviceSoftwareService {

    private static final Duration HANDLED_CHANGE_WINDOW = Duration.ofHours(24);
    private static final long HANDLED_CHANGE_CAPACITY = 100_000;

    private final FleetHostResolver fleetHostResolver;
    private final MachineFleetMembership machineFleetMembership;
    private final FleetHostSoftwareCache fleetHostSoftwareCache;
    private final DeviceSoftwareRepository deviceSoftwareRepository;
    private final MachineRepository machineRepository;

    private final Cache<String, Boolean> handledChanges = Caffeine.newBuilder()
            .expireAfterWrite(HANDLED_CHANGE_WINDOW)
            .maximumSize(HANDLED_CHANGE_CAPACITY)
            .build();

    public void syncHostSoftware(FleetHostSoftwareEvent event) {
        if (!event.hasSoftwareChanges() || isHandled(event)) {
            return;
        }
        String fleetHostId = String.valueOf(event.getHostId());
        if (!fleetHostResolver.isResolvable(fleetHostId)) {
            log.debug("[software-cdc] Fleet host {} is not connected to a machine, skipping", fleetHostId);
            return;
        }
        FleetHostRef host = fleetHostResolver.resolve(fleetHostId);
        if (machineFleetMembership.isInFleet(host)) {
            saveReportedSoftware(host, event);
        } else {
            log.debug("[software-cdc] machine {} of Fleet host {} is out of the fleet, skipping",
                    host.machineId(), fleetHostId);
        }
        markHandled(event);
    }

    private boolean isHandled(FleetHostSoftwareEvent event) {
        String key = changeKey(event);
        return handledChanges.getIfPresent(key) != null;
    }

    private void markHandled(FleetHostSoftwareEvent event) {
        String key = changeKey(event);
        handledChanges.put(key, Boolean.TRUE);
    }

    private static String changeKey(FleetHostSoftwareEvent event) {
        return event.getHostId() + ":" + event.getCommit();
    }

    private void saveReportedSoftware(FleetHostRef host, FleetHostSoftwareEvent event) {
        FleetHostSoftware reported = reportedSoftware(host, event);
        Map<Long, DeviceSoftware> storedByTitle = storedByTitle(host);
        Optional<String> organizationId = currentOrganizationId(host);

        List<DeviceSoftware> reportedRows = reportedRows(host, reported, storedByTitle);
        organizationId.ifPresent(id -> reportedRows.forEach(row -> row.setOrganizationId(id)));
        List<DeviceSoftware> changedRows = changedRows(reportedRows, storedByTitle);
        List<String> removedIds = removedIds(reported, storedByTitle);

        persist(changedRows, removedIds);
    }

    private FleetHostSoftware reportedSoftware(FleetHostRef host, FleetHostSoftwareEvent event) {
        String tenantId = host.tenantId();
        Long hostId = event.getHostId();
        String commit = event.getCommit();
        return fleetHostSoftwareCache.hostSoftware(tenantId, hostId, commit);
    }

    private Map<Long, DeviceSoftware> storedByTitle(FleetHostRef host) {
        String tenantId = host.tenantId();
        String machineId = host.machineId();
        return deviceSoftwareRepository.findByTenantIdAndMachineId(tenantId, machineId).stream()
                .collect(Collectors.toMap(DeviceSoftware::getSoftwareTitleId, Function.identity(), (first, second) -> second));
    }

    private Optional<String> currentOrganizationId(FleetHostRef host) {
        String tenantId = host.tenantId();
        String machineId = host.machineId();
        List<String> machineIds = List.of(machineId);
        Map<String, String> organizationIds = machineRepository.findCurrentOrganizationIds(tenantId, machineIds);
        String organizationId = organizationIds.get(machineId);
        return Optional.ofNullable(organizationId);
    }

    private void persist(List<DeviceSoftware> changedRows, List<String> removedIds) {
        if (!changedRows.isEmpty()) {
            deviceSoftwareRepository.upsertByTitle(changedRows);
        }
        if (!removedIds.isEmpty()) {
            deviceSoftwareRepository.deleteAllById(removedIds);
        }
    }

    private static List<DeviceSoftware> reportedRows(FleetHostRef host, FleetHostSoftware reported,
                                                     Map<Long, DeviceSoftware> storedByTitle) {
        return reported.titles().stream()
                .map(title -> reportedRow(host, title, storedByTitle))
                .toList();
    }

    private static DeviceSoftware reportedRow(FleetHostRef host, HostSoftwareTitle title,
                                              Map<Long, DeviceSoftware> storedByTitle) {
        DeviceSoftware row = DeviceSoftwareRowMapper.toRow(host, title);
        Long titleId = title.getId();
        DeviceSoftware stored = storedByTitle.get(titleId);
        if (stored != null) {
            row.setId(stored.getId());
            row.setOrganizationId(stored.getOrganizationId());
            row.setUpdatedAt(stored.getUpdatedAt());
        }
        return row;
    }

    private static List<DeviceSoftware> changedRows(List<DeviceSoftware> reportedRows,
                                                    Map<Long, DeviceSoftware> storedByTitle) {
        List<DeviceSoftware> changedRows = reportedRows.stream()
                .filter(row -> isChanged(row, storedByTitle))
                .toList();
        Instant now = Instant.now();
        changedRows.forEach(row -> row.setUpdatedAt(now));
        return changedRows;
    }

    private static boolean isChanged(DeviceSoftware row, Map<Long, DeviceSoftware> storedByTitle) {
        Long titleId = row.getSoftwareTitleId();
        DeviceSoftware stored = storedByTitle.get(titleId);
        return !row.equals(stored);
    }

    private static List<String> removedIds(FleetHostSoftware reported, Map<Long, DeviceSoftware> storedByTitle) {
        if (!reported.complete()) {
            return List.of();
        }
        Set<Long> reportedTitleIds = reported.titles().stream()
                .map(HostSoftwareTitle::getId)
                .collect(Collectors.toSet());
        return storedByTitle.values().stream()
                .filter(row -> !reportedTitleIds.contains(row.getSoftwareTitleId()))
                .map(DeviceSoftware::getId)
                .toList();
    }
}
