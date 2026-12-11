package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.DiskEncryptionOrganization;
import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineOrganizationView;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.DISK_ENCRYPTION_UPDATE;
import static org.apache.commons.lang3.StringUtils.isBlank;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class WindowsDiskEncryptionService {

    static final int FLEET_BATCH_SIZE = 500;
    static final Duration SAVE_LEASE = Duration.ofMinutes(5);
    static final String SAVED_ELSEWHERE = "Someone else is saving the disk encryption settings. Try again in a minute.";
    private static final Comparator<Organization> BY_NAME = Comparator.comparing(Organization::getName,
            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER));

    private final WindowsDiskEncryptionSettingsRepository settingsRepository;
    private final OrganizationRepository organizationRepository;
    private final MachineRepository machineRepository;
    private final FleetHostIdResolver fleetHostIdResolver;
    private final FleetMdmClientProvider fleetMdmClientProvider;
    private final TenantIdProvider tenantIdProvider;

    public WindowsDiskEncryption getWindowsDiskEncryption() {
        WindowsDiskEncryptionSettings settings = settingsRepository.findFirstBy()
                .orElseGet(WindowsDiskEncryptionSettings::new);
        return view(settings);
    }

    public List<DiskEncryptionOrganization> getOrganizations(Collection<String> requiredOrganizationIds) {
        Set<String> required = Set.copyOf(requiredOrganizationIds);
        return organizationRepository.findAll().stream()
                .filter(organization -> !organization.isDeleted() && !organization.isArchived())
                .sorted(BY_NAME)
                .map(organization -> DiskEncryptionOrganization.builder()
                        .organizationId(organization.getOrganizationId())
                        .organization(organization)
                        .required(required.contains(organization.getOrganizationId()))
                        .build())
                .toList();
    }

    @Audited(action = DISK_ENCRYPTION_UPDATE, compare = false, storeIfUnchanged = true,
            details = "organizationIds=#organizationIds")
    public WindowsDiskEncryption updateWindowsDiskEncryption(@NotNull List<String> organizationIds,
                                                             @NotBlank String updatedBy) {
        Set<String> required = knownOrganizationIds(organizationIds);
        FleetMdmClient fleet = fleetMdmClientProvider.client();
        WindowsDiskEncryptionSettings settings = settingsRepository.findFirstBy().orElseGet(this::newSettings);
        Set<String> released = possiblyRequiredInFleet(settings);
        released.removeAll(required);
        WindowsDiskEncryptionSettings claimed = claimForSaving(settings, required);
        FleetHostCounts applied = applyInFleet(fleet, claimed, required, released);
        WindowsDiskEncryptionSettings saved = storeSaved(claimed, required, updatedBy);
        log.info("Disk encryption required for {} organizations: Fleet applied it to {} hosts and lifted it on {}",
                required.size(), applied.required(), applied.released());
        return view(saved);
    }

    private static Set<String> possiblyRequiredInFleet(WindowsDiskEncryptionSettings settings) {
        Set<String> possiblyRequired = new LinkedHashSet<>(settings.getOrganizationIds());
        possiblyRequired.addAll(settings.getOrganizationIdsSentToFleet());
        return possiblyRequired;
    }

    private WindowsDiskEncryptionSettings claimForSaving(WindowsDiskEncryptionSettings settings, Set<String> required) {
        Instant now = Instant.now();
        Instant savingUntil = settings.getSavingUntil();
        boolean savingElsewhere = savingUntil != null && savingUntil.isAfter(now);
        if (savingElsewhere) {
            throw new ConflictException(SAVED_ELSEWHERE);
        }
        Set<String> sentToFleet = possiblyRequiredInFleet(settings);
        sentToFleet.addAll(required);
        settings.setOrganizationIdsSentToFleet(new ArrayList<>(sentToFleet));
        settings.setSavingUntil(now.plus(SAVE_LEASE));
        return saveClaimed(settings);
    }

    private FleetHostCounts applyInFleet(FleetMdmClient fleet, WindowsDiskEncryptionSettings claimed,
                                         Set<String> required, Set<String> released) {
        try {
            List<Long> requiredHostIds = windowsHostIds(required);
            List<Long> releasedHostIds = windowsHostIds(released);
            long requiredHosts = sendToFleet(requiredHostIds, fleet::requireHostDiskEncryption);
            long releasedHosts = sendToFleet(releasedHostIds, fleet::liftHostDiskEncryption);
            return new FleetHostCounts(requiredHosts, releasedHosts);
        } catch (RuntimeException notApplied) {
            release(claimed);
            throw notApplied;
        }
    }

    private WindowsDiskEncryptionSettings storeSaved(WindowsDiskEncryptionSettings claimed, Set<String> required,
                                                     String updatedBy) {
        claimed.setOrganizationIds(new ArrayList<>(required));
        claimed.setOrganizationIdsSentToFleet(new ArrayList<>(required));
        claimed.setUpdatedAt(Instant.now());
        claimed.setUpdatedBy(updatedBy);
        claimed.setSavingUntil(null);
        return saveClaimed(claimed);
    }

    private WindowsDiskEncryptionSettings newSettings() {
        return WindowsDiskEncryptionSettings.builder().tenantId(tenantIdProvider.getTenantId()).build();
    }

    private WindowsDiskEncryptionSettings saveClaimed(WindowsDiskEncryptionSettings settings) {
        try {
            return settingsRepository.save(settings);
        } catch (OptimisticLockingFailureException | DuplicateKeyException concurrentSave) {
            throw new ConflictException(SAVED_ELSEWHERE);
        }
    }

    private void release(WindowsDiskEncryptionSettings sending) {
        Instant claimedUntil = sending.getSavingUntil();
        sending.setSavingUntil(null);
        try {
            settingsRepository.save(sending);
        } catch (DataAccessException releaseFailure) {
            log.error("Failed to release the disk encryption settings after a failed save; they stay claimed until {}",
                    claimedUntil, releaseFailure);
        }
    }

    private Set<String> knownOrganizationIds(List<String> organizationIds) {
        if (organizationIds.stream().anyMatch(id -> isBlank(id))) {
            throw new BadRequestException("An organization id is blank");
        }
        Set<String> requested = new LinkedHashSet<>(organizationIds);
        if (requested.isEmpty()) {
            return requested;
        }
        Set<String> known = organizationRepository.findByOrganizationIdIn(requested).stream()
                .filter(organization -> !organization.isDeleted())
                .map(Organization::getOrganizationId)
                .collect(Collectors.toSet());
        List<String> unknown = requested.stream().filter(id -> !known.contains(id)).toList();
        if (!unknown.isEmpty()) {
            throw new BadRequestException("Not an organization of the workspace: " + String.join(", ", unknown));
        }
        return requested;
    }

    private List<Long> windowsHostIds(Collection<String> organizationIds) {
        if (organizationIds.isEmpty()) {
            return List.of();
        }
        List<String> machineIds = machineRepository
                .findByStatusInAndOsTypeAndOrganizationIdIn(DeviceStatus.CONNECTED, OsType.WINDOWS, organizationIds)
                .stream()
                .map(MachineOrganizationView::getMachineId)
                .toList();
        return fleetHostIdResolver.resolveAll(machineIds).values().stream().sorted().toList();
    }

    private static long sendToFleet(List<Long> hostIds, ToLongFunction<List<Long>> call) {
        long applied = 0;
        for (int start = 0; start < hostIds.size(); start += FLEET_BATCH_SIZE) {
            applied += call.applyAsLong(hostIds.subList(start, Math.min(start + FLEET_BATCH_SIZE, hostIds.size())));
        }
        return applied;
    }

    private static WindowsDiskEncryption view(WindowsDiskEncryptionSettings settings) {
        List<String> organizationIds = List.copyOf(settings.getOrganizationIds());
        return WindowsDiskEncryption.builder()
                .organizationIds(organizationIds)
                .updatedAt(settings.getUpdatedAt())
                .updatedBy(settings.getUpdatedBy())
                .build();
    }

    private record FleetHostCounts(long required, long released) {
    }
}
