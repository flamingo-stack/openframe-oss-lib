package com.openframe.stream.service.software;

import com.openframe.data.document.rmm.software.DeviceSoftware;
import com.openframe.data.document.rmm.software.InstalledVersion;
import com.openframe.data.repository.rmm.software.DeviceSoftwareRepository;
import com.openframe.sdk.fleetmdm.model.HostSoftwareInstalledVersion;
import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;
import com.openframe.stream.handler.software.FleetHostResolver.FleetHostRef;
import com.openframe.stream.handler.software.FleetHostSoftware;
import com.openframe.stream.handler.software.FleetHostSoftwareCache;
import com.openframe.stream.model.fleet.FleetSoftwareVersion;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashSet;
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
public class DeviceSoftwareFullSync {

    private static final String FULL_SYNC = "full-sync";

    private final FleetHostSoftwareCache fleetHostSoftwareCache;
    private final FleetSoftwareRepository fleetSoftwareRepository;
    private final DeviceSoftwareRepository deviceSoftwareRepository;
    private final DeviceOrganizationResolver deviceOrganizationResolver;

    public void sync(FleetHostRef host, Long hostId) {
        FleetHostSoftware reported = fleetHostSoftwareCache.hostSoftware(host.tenantId(), hostId, FULL_SYNC);
        Map<Long, List<FleetSoftwareVersion>> installedByTitle = installedByTitle(host, hostId);
        Map<Long, DeviceSoftware> storedByTitle = storedByTitle(host);
        Optional<String> organizationId = deviceOrganizationResolver.organizationIdOf(host);

        List<DeviceSoftware> reportedRows = reportedRows(host, reported, installedByTitle, storedByTitle);
        organizationId.ifPresent(id -> reportedRows.forEach(row -> row.setOrganizationId(id)));
        List<DeviceSoftware> changedRows = changedRows(reportedRows, storedByTitle);
        List<String> removedIds = removedIds(reported, storedByTitle);

        persist(changedRows, removedIds);
        log.info("[software-cdc] full sync of Fleet host {}: {} row(s) saved, {} removed",
                hostId, changedRows.size(), removedIds.size());
    }

    private Map<Long, List<FleetSoftwareVersion>> installedByTitle(FleetHostRef host, Long hostId) {
        List<Long> softwareIds = fleetHostSoftwareCache.installedSoftwareIds(host.tenantId(), hostId);
        List<FleetSoftwareVersion> copied = fleetSoftwareRepository.findSoftware(softwareIds);
        requireAllCopied(softwareIds, copied);
        return copied.stream()
                .filter(software -> software.getTitleId() != null)
                .collect(Collectors.groupingBy(FleetSoftwareVersion::getTitleId));
    }

    private static void requireAllCopied(List<Long> softwareIds, List<FleetSoftwareVersion> copied) {
        Set<Long> missingIds = new HashSet<>(softwareIds);
        copied.forEach(software -> missingIds.remove(software.getId()));
        if (!missingIds.isEmpty()) {
            throw new FleetSoftwareNotCopiedException(missingIds);
        }
    }

    private Map<Long, DeviceSoftware> storedByTitle(FleetHostRef host) {
        String tenantId = host.tenantId();
        String machineId = host.machineId();
        return deviceSoftwareRepository.findByTenantIdAndMachineId(tenantId, machineId).stream()
                .collect(Collectors.toMap(DeviceSoftware::getSoftwareTitleId, Function.identity(), (first, second) -> second));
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
                                                     Map<Long, List<FleetSoftwareVersion>> installedByTitle,
                                                     Map<Long, DeviceSoftware> storedByTitle) {
        return reported.titles().stream()
                .filter(title -> installedByTitle.containsKey(title.getId()))
                .map(title -> reportedRow(host, title, installedByTitle, storedByTitle))
                .toList();
    }

    private static DeviceSoftware reportedRow(FleetHostRef host, HostSoftwareTitle title,
                                              Map<Long, List<FleetSoftwareVersion>> installedByTitle,
                                              Map<Long, DeviceSoftware> storedByTitle) {
        List<FleetSoftwareVersion> installed = installedByTitle.get(title.getId());
        List<InstalledVersion> installedVersions = installedVersions(title, installed);
        DeviceSoftware row = DeviceSoftwareRowMapper.toRow(host, title, installedVersions);
        Long titleId = title.getId();
        DeviceSoftware stored = storedByTitle.get(titleId);
        if (stored != null) {
            row.setId(stored.getId());
            row.setOrganizationId(stored.getOrganizationId());
            row.setUpdatedAt(stored.getUpdatedAt());
        }
        return row;
    }

    private static List<InstalledVersion> installedVersions(HostSoftwareTitle title, List<FleetSoftwareVersion> installed) {
        Map<String, HostSoftwareInstalledVersion> reportedByVersion = DeviceSoftwareRowMapper.installedVersionsOf(title).stream()
                .filter(reported -> reported.getVersion() != null)
                .collect(Collectors.toMap(HostSoftwareInstalledVersion::getVersion, Function.identity(), (first, second) -> first));
        return installed.stream()
                .map(software -> installedVersion(software, reportedByVersion))
                .toList();
    }

    private static InstalledVersion installedVersion(FleetSoftwareVersion software,
                                                     Map<String, HostSoftwareInstalledVersion> reportedByVersion) {
        HostSoftwareInstalledVersion reported = reportedByVersion.get(software.getVersion());
        return reported == null
                ? DeviceSoftwareRowMapper.toInstalledVersion(software)
                : DeviceSoftwareRowMapper.toInstalledVersion(software, reported);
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
