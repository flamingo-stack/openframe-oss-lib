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
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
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
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.DISK_ENCRYPTION_UPDATE;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class WindowsDiskEncryptionService {

    static final int FLEET_BATCH_SIZE = 500;
    static final Set<DeviceStatus> IN_ORGANIZATION = EnumSet.complementOf(EnumSet.copyOf(DeviceStatus.FROZEN));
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
        List<String> organizationIds = notDeleted(settings.getOrganizationIds());
        return view(settings, organizationIds);
    }

    public List<DiskEncryptionOrganization> getOrganizations(Collection<String> requiredOrganizationIds) {
        Set<String> required = Set.copyOf(requiredOrganizationIds);
        return organizationRepository.findAll().stream()
                .filter(organization -> !organization.isDeleted() && !organization.isArchived())
                .sorted(BY_NAME)
                .map(organization -> DiskEncryptionOrganization.builder()
                        .organizationId(organization.getOrganizationId())
                        .required(required.contains(organization.getOrganizationId()))
                        .build())
                .toList();
    }

    @Audited(action = DISK_ENCRYPTION_UPDATE, compare = false, storeIfUnchanged = true,
            details = "organizationIds=#organizationIds")
    public WindowsDiskEncryption updateWindowsDiskEncryption(@NotNull List<String> organizationIds,
                                                             @NotBlank String updatedBy) {
        refuseBlank(organizationIds);
        WindowsDiskEncryptionSettings settings = settingsRepository.findFirstBy().orElseGet(this::newSettings);
        Set<String> required = requiredOrganizations(organizationIds, settings.getOrganizationIds());
        FleetMdmClient fleet = fleetMdmClientProvider.client();
        refuseWhileSavedElsewhere(settings);
        OrganizationHosts hosts = organizationHosts(required);
        List<Long> requiredHostIds = hosts.connected();
        List<Long> releasedHostIds = noLongerRequired(settings, hosts.all());
        List<Long> sentAfterSave = stillSentToFleet(settings, requiredHostIds, hosts.all());
        WindowsDiskEncryptionSettings claimed = claimForSaving(settings, requiredHostIds);
        FleetHostCounts applied = applyInFleet(fleet, claimed, requiredHostIds, releasedHostIds);
        WindowsDiskEncryptionSettings saved = storeSaved(claimed, required, sentAfterSave, updatedBy);
        log.info("Disk encryption required for {} organizations: Fleet applied it to {} hosts and lifted it on {}",
                required.size(), applied.required(), applied.released());
        return view(saved, saved.getOrganizationIds());
    }

    private static void refuseWhileSavedElsewhere(WindowsDiskEncryptionSettings settings) {
        Instant savingUntil = settings.getSavingUntil();
        boolean savingElsewhere = savingUntil != null && savingUntil.isAfter(Instant.now());
        if (savingElsewhere) {
            throw new ConflictException(SAVED_ELSEWHERE);
        }
    }

    private static List<Long> noLongerRequired(WindowsDiskEncryptionSettings settings,
                                               Set<Long> hostIdsOfRequiredOrganizations) {
        return settings.getHostIdsSentToFleet().stream()
                .filter(hostId -> !hostIdsOfRequiredOrganizations.contains(hostId))
                .distinct()
                .sorted()
                .toList();
    }

    private static List<Long> stillSentToFleet(WindowsDiskEncryptionSettings settings, List<Long> requiredHostIds,
                                               Set<Long> hostIdsOfRequiredOrganizations) {
        Set<Long> sent = new LinkedHashSet<>(requiredHostIds);
        settings.getHostIdsSentToFleet().stream()
                .filter(hostIdsOfRequiredOrganizations::contains)
                .forEach(sent::add);
        return new ArrayList<>(sent);
    }

    private WindowsDiskEncryptionSettings claimForSaving(WindowsDiskEncryptionSettings settings,
                                                         List<Long> requiredHostIds) {
        Set<Long> sentToFleet = new LinkedHashSet<>(settings.getHostIdsSentToFleet());
        sentToFleet.addAll(requiredHostIds);
        settings.setHostIdsSentToFleet(new ArrayList<>(sentToFleet));
        settings.setSavingUntil(Instant.now().plus(SAVE_LEASE));
        return saveClaimed(settings);
    }

    private FleetHostCounts applyInFleet(FleetMdmClient fleet, WindowsDiskEncryptionSettings claimed,
                                         List<Long> requiredHostIds, List<Long> releasedHostIds) {
        try {
            long requiredHosts = sendToFleet(requiredHostIds, fleet::requireHostDiskEncryption);
            long releasedHosts = sendToFleet(releasedHostIds, fleet::liftHostDiskEncryption);
            return new FleetHostCounts(requiredHosts, releasedHosts);
        } catch (RuntimeException notApplied) {
            release(claimed);
            throw notApplied;
        }
    }

    private WindowsDiskEncryptionSettings storeSaved(WindowsDiskEncryptionSettings claimed, Set<String> required,
                                                     List<Long> sentAfterSave, String updatedBy) {
        claimed.setOrganizationIds(new ArrayList<>(required));
        claimed.setHostIdsSentToFleet(sentAfterSave);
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

    private static void refuseBlank(List<String> organizationIds) {
        if (organizationIds.stream().anyMatch(StringUtils::isBlank)) {
            throw new BadRequestException("An organization id is blank");
        }
    }

    private Set<String> requiredOrganizations(List<String> requestedIds, List<String> savedIds) {
        Set<String> requested = new LinkedHashSet<>(requestedIds);
        Set<String> saved = new LinkedHashSet<>(savedIds);
        Set<String> lookedUp = new LinkedHashSet<>(requested);
        lookedUp.addAll(saved);
        if (lookedUp.isEmpty()) {
            return requested;
        }
        Map<String, Organization> organizations = organizationsById(lookedUp);
        List<String> refused = requested.stream()
                .filter(id -> !saved.contains(id) && !isActive(organizations.get(id)))
                .toList();
        if (!refused.isEmpty()) {
            throw new BadRequestException("Not an active organization of the workspace: " + String.join(", ", refused));
        }
        Set<String> required = new LinkedHashSet<>();
        requested.stream().filter(id -> isNotDeleted(organizations.get(id))).forEach(required::add);
        saved.stream().filter(id -> isArchived(organizations.get(id))).forEach(required::add);
        return required;
    }

    private List<String> notDeleted(List<String> organizationIds) {
        if (organizationIds.isEmpty()) {
            return List.of();
        }
        Map<String, Organization> organizations = organizationsById(new LinkedHashSet<>(organizationIds));
        return organizationIds.stream().filter(id -> isNotDeleted(organizations.get(id))).toList();
    }

    private Map<String, Organization> organizationsById(Set<String> organizationIds) {
        return organizationRepository.findByOrganizationIdIn(organizationIds).stream()
                .collect(Collectors.toMap(Organization::getOrganizationId, organization -> organization,
                        (first, second) -> first));
    }

    private static boolean isActive(Organization organization) {
        return isNotDeleted(organization) && !organization.isArchived();
    }

    private static boolean isNotDeleted(Organization organization) {
        return organization != null && !organization.isDeleted();
    }

    private static boolean isArchived(Organization organization) {
        return organization != null && organization.isArchived();
    }

    private OrganizationHosts organizationHosts(Collection<String> organizationIds) {
        if (organizationIds.isEmpty()) {
            return new OrganizationHosts(List.of(), Set.of());
        }
        List<String> machineIds = windowsMachineIds(IN_ORGANIZATION, organizationIds);
        Set<String> connectedMachineIds = Set.copyOf(windowsMachineIds(DeviceStatus.CONNECTED, organizationIds));
        Map<String, Long> hostIds = fleetHostIdResolver.resolveAll(machineIds);
        List<Long> connected = machineIds.stream()
                .filter(connectedMachineIds::contains)
                .map(hostIds::get)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
        return new OrganizationHosts(connected, Set.copyOf(hostIds.values()));
    }

    private List<String> windowsMachineIds(Collection<DeviceStatus> statuses, Collection<String> organizationIds) {
        return machineRepository.findByStatusInAndOsTypeAndOrganizationIdIn(statuses, OsType.WINDOWS, organizationIds)
                .stream()
                .map(MachineIdView::getMachineId)
                .toList();
    }

    private static long sendToFleet(List<Long> hostIds, ToLongFunction<List<Long>> call) {
        long applied = 0;
        for (int start = 0; start < hostIds.size(); start += FLEET_BATCH_SIZE) {
            applied += call.applyAsLong(hostIds.subList(start, Math.min(start + FLEET_BATCH_SIZE, hostIds.size())));
        }
        return applied;
    }

    private static WindowsDiskEncryption view(WindowsDiskEncryptionSettings settings, List<String> organizationIds) {
        return WindowsDiskEncryption.builder()
                .organizationIds(List.copyOf(organizationIds))
                .updatedAt(settings.getUpdatedAt())
                .updatedBy(settings.getUpdatedBy())
                .build();
    }

    private record FleetHostCounts(long required, long released) {}

    private record OrganizationHosts(List<Long> connected, Set<Long> all) {}
}
