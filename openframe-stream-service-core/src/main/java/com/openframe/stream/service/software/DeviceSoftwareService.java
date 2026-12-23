package com.openframe.stream.service.software;

import com.openframe.data.document.rmm.software.DeviceSoftware;
import com.openframe.data.document.rmm.software.InstalledVersion;
import com.openframe.data.repository.rmm.software.DeviceSoftwareRepository;
import com.openframe.stream.handler.software.FleetHostResolver;
import com.openframe.stream.handler.software.FleetHostResolver.FleetHostRef;
import com.openframe.stream.handler.software.MachineFleetMembership;
import com.openframe.stream.model.fleet.FleetHostSoftwareRow;
import com.openframe.stream.model.fleet.FleetRowEvent;
import com.openframe.stream.model.fleet.FleetSoftwareTitle;
import com.openframe.stream.model.fleet.FleetSoftwareVersion;
import com.openframe.stream.model.fleet.FleetWindowsDetailsRow;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

@Service
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceSoftwareService {

    private final FleetHostResolver fleetHostResolver;
    private final MachineFleetMembership machineFleetMembership;
    private final FleetSoftwareRepository fleetSoftwareRepository;
    private final DeviceSoftwareRepository deviceSoftwareRepository;
    private final DeviceOrganizationResolver deviceOrganizationResolver;
    private final DeviceSoftwareFullSync deviceSoftwareFullSync;

    public void syncHostSoftware(FleetRowEvent<FleetHostSoftwareRow> event) {
        if (!event.hasTrackedChanges()) {
            return;
        }
        FleetHostSoftwareRow row = event.getRow();
        Long softwareId = row.getSoftwareId();
        Consumer<FleetHostRef> change = event.isDelete()
                ? host -> removeVersion(host, softwareId)
                : host -> addVersion(host, softwareId);
        applyToDevice(row.getHostId(), change);
    }

    public void syncWindowsDetails(FleetRowEvent<FleetWindowsDetailsRow> event) {
        if (event.isDelete() || !event.hasTrackedChanges()) {
            return;
        }
        FleetWindowsDetailsRow details = event.getRow();
        applyToDevice(details.getHostId(), host -> saveDetails(host, details));
    }

    public void moveToTitle(FleetSoftwareVersion software) {
        Long softwareId = software.getId();
        deviceSoftwareRepository.findByInstalledVersionsSoftwareId(softwareId).stream()
                .filter(row -> !row.getSoftwareTitleId().equals(software.getTitleId()))
                .forEach(row -> moveVersion(row, software));
    }

    private void applyToDevice(Long hostId, Consumer<FleetHostRef> change) {
        String fleetHostId = String.valueOf(hostId);
        if (!fleetHostResolver.isResolvable(fleetHostId)) {
            return;
        }
        FleetHostRef host = fleetHostResolver.resolve(fleetHostId);
        if (!machineFleetMembership.isInFleet(host)) {
            return;
        }
        if (isSynced(host)) {
            change.accept(host);
        } else {
            deviceSoftwareFullSync.sync(host, hostId);
        }
    }

    private boolean isSynced(FleetHostRef host) {
        return deviceSoftwareRepository.existsByTenantIdAndMachineIdAndInstalledVersionsNotNull(host.tenantId(), host.machineId());
    }

    private void addVersion(FleetHostRef host, Long softwareId) {
        if (findRowOfVersion(host, softwareId).isPresent()) {
            return;
        }
        FleetSoftwareVersion software = copiedSoftware(softwareId);
        InstalledVersion installedVersion = DeviceSoftwareRowMapper.toInstalledVersion(software);
        putVersion(host, software, installedVersion);
    }

    private void saveDetails(FleetHostRef host, FleetWindowsDetailsRow details) {
        Long softwareId = details.getSoftwareId();
        Optional<InstalledVersion> stored = findRowOfVersion(host, softwareId).map(row -> versionOf(row, softwareId));
        FleetSoftwareVersion software = copiedSoftware(softwareId);
        InstalledVersion installedVersion = stored.orElseGet(() -> DeviceSoftwareRowMapper.toInstalledVersion(software));
        InstalledVersion detailed = DeviceSoftwareRowMapper.withDetails(installedVersion, details);
        if (stored.filter(detailed::equals).isEmpty()) {
            putVersion(host, software, detailed);
        }
    }

    private void removeVersion(FleetHostRef host, Long softwareId) {
        findRowOfVersion(host, softwareId).ifPresent(row -> removeVersion(row, softwareId));
    }

    private void removeVersion(DeviceSoftware row, Long softwareId) {
        List<InstalledVersion> remaining = versionsWithout(row, softwareId);
        if (remaining.isEmpty()) {
            deviceSoftwareRepository.deleteById(row.getId());
        } else {
            save(row, remaining);
        }
    }

    private void moveVersion(DeviceSoftware row, FleetSoftwareVersion software) {
        Long softwareId = software.getId();
        FleetHostRef host = new FleetHostRef(row.getTenantId(), row.getMachineId());
        InstalledVersion installedVersion = versionOf(row, softwareId);
        putVersion(host, software, installedVersion);
        removeVersion(row, softwareId);
    }

    private void putVersion(FleetHostRef host, FleetSoftwareVersion software, InstalledVersion installedVersion) {
        DeviceSoftware row = findRowOfTitle(host, software).orElseGet(() -> newRow(host, software));
        List<InstalledVersion> others = versionsWithout(row, software.getId());
        List<InstalledVersion> installedVersions = Stream.concat(others.stream(), Stream.of(installedVersion)).toList();
        save(row, installedVersions);
    }

    private void save(DeviceSoftware row, List<InstalledVersion> installedVersions) {
        DeviceSoftwareRowMapper.applyVersions(row, installedVersions);
        row.setUpdatedAt(Instant.now());
        deviceSoftwareRepository.upsertByTitle(List.of(row));
    }

    private DeviceSoftware newRow(FleetHostRef host, FleetSoftwareVersion software) {
        FleetSoftwareTitle title = fleetSoftwareRepository.findTitle(software.getTitleId())
                .orElseThrow(() -> new FleetSoftwareNotCopiedException(List.of(software.getId())));
        DeviceSoftware row = DeviceSoftwareRowMapper.toRow(host, title);
        deviceOrganizationResolver.organizationIdOf(host).ifPresent(row::setOrganizationId);
        return row;
    }

    private FleetSoftwareVersion copiedSoftware(Long softwareId) {
        return fleetSoftwareRepository.findSoftware(softwareId)
                .filter(software -> software.getTitleId() != null)
                .orElseThrow(() -> new FleetSoftwareNotCopiedException(List.of(softwareId)));
    }

    private Optional<DeviceSoftware> findRowOfVersion(FleetHostRef host, Long softwareId) {
        return deviceSoftwareRepository.findFirstByTenantIdAndMachineIdAndInstalledVersionsSoftwareId(
                host.tenantId(), host.machineId(), softwareId);
    }

    private Optional<DeviceSoftware> findRowOfTitle(FleetHostRef host, FleetSoftwareVersion software) {
        return deviceSoftwareRepository.findByTenantIdAndMachineIdAndSoftwareTitleId(
                host.tenantId(), host.machineId(), software.getTitleId());
    }

    private static InstalledVersion versionOf(DeviceSoftware row, Long softwareId) {
        return row.getInstalledVersions().stream()
                .filter(version -> softwareId.equals(version.getSoftwareId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No version " + softwareId + " in row " + row.getId()));
    }

    private static List<InstalledVersion> versionsWithout(DeviceSoftware row, Long softwareId) {
        return Optional.ofNullable(row.getInstalledVersions()).stream()
                .flatMap(List::stream)
                .filter(version -> !softwareId.equals(version.getSoftwareId()))
                .toList();
    }
}
