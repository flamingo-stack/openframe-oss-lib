package com.openframe.stream.handler.software;

import com.openframe.data.document.rmm.software.DeviceSoftware;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.software.DeviceSoftwareRepository;
import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;
import com.openframe.stream.handler.software.FleetHostResolver.FleetHostRef;
import com.openframe.stream.model.fleet.HostSoftwareChange;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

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
public class DeviceSoftwareSaver {

    private final FleetHostSoftwareCache fleetHostSoftwareCache;
    private final DeviceSoftwareRepository deviceSoftwareRepository;
    private final MachineRepository machineRepository;

    public void save(FleetHostRef host, HostSoftwareChange change) {
        FleetHostSoftware reported = reportedSoftware(host, change);
        Map<Long, DeviceSoftware> storedByTitle = storedByTitle(host);
        Optional<String> organizationId = currentOrganizationId(host);

        List<DeviceSoftware> reportedRows = reportedRows(host, reported, storedByTitle);
        organizationId.ifPresent(id -> reportedRows.forEach(row -> row.setOrganizationId(id)));
        List<DeviceSoftware> changedRows = changedRows(reportedRows, storedByTitle);
        List<String> removedIds = removedIds(reported, storedByTitle);

        persist(changedRows, removedIds);
    }

    private FleetHostSoftware reportedSoftware(FleetHostRef host, HostSoftwareChange change) {
        String tenantId = host.tenantId();
        long hostId = change.getHostId();
        String commit = change.getCommit();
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
                .filter(row -> !row.equals(storedByTitle.get(row.getSoftwareTitleId())))
                .toList();
        Instant now = Instant.now();
        changedRows.forEach(row -> row.setUpdatedAt(now));
        return changedRows;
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
