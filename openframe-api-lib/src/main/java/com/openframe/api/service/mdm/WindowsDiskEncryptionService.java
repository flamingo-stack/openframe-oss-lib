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
import com.openframe.sdk.fleetmdm.FleetMdmClient.DiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.DISK_ENCRYPTION_UPDATE;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class WindowsDiskEncryptionService {

    static final Set<DeviceStatus> IN_ORGANIZATION = EnumSet.complementOf(EnumSet.copyOf(DeviceStatus.FROZEN));
    static final String CHANGED_MEANWHILE = "The disk encryption settings changed while you were saving. Reload them and try again.";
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
                .filter(WindowsDiskEncryptionService::isActive)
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
        WindowsDiskEncryptionSettings saved = store(settings, required, updatedBy);
        if (!applyInFleet(fleet, saved, windowsHostIds(required))) {
            return getWindowsDiskEncryption();
        }
        return view(saved, saved.getOrganizationIds());
    }

    private WindowsDiskEncryptionSettings store(WindowsDiskEncryptionSettings settings, Set<String> required,
                                                String updatedBy) {
        settings.setOrganizationIds(new ArrayList<>(required));
        settings.setGeneration(settings.getGeneration() + 1);
        settings.setUpdatedAt(Instant.now());
        settings.setUpdatedBy(updatedBy);
        try {
            return settingsRepository.save(settings);
        } catch (OptimisticLockingFailureException | DuplicateKeyException concurrentSave) {
            throw new ConflictException(CHANGED_MEANWHILE);
        }
    }

    private static boolean applyInFleet(FleetMdmClient fleet, WindowsDiskEncryptionSettings saved, List<Long> hostIds) {
        try {
            DiskEncryptionHosts replaced = fleet.replaceHostDiskEncryption(hostIds, saved.getGeneration(), null);
            log.info("Disk encryption generation {} for {} organizations: {} hosts required in Fleet, {} added, {} lifted",
                    saved.getGeneration(), saved.getOrganizationIds().size(), replaced.hosts(), replaced.added(),
                    replaced.lifted());
            return true;
        } catch (FleetMdmApiException failure) {
            if (failure.getStatusCode() != HttpStatus.CONFLICT.value()) {
                throw failure;
            }
            log.info("Fleet already applied a newer disk encryption save than generation {}", saved.getGeneration());
            return false;
        }
    }

    private WindowsDiskEncryptionSettings newSettings() {
        return WindowsDiskEncryptionSettings.builder().tenantId(tenantIdProvider.getTenantId()).build();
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

    private List<Long> windowsHostIds(Collection<String> organizationIds) {
        if (organizationIds.isEmpty()) {
            return List.of();
        }
        return fleetHostIdResolver.resolveAll(windowsMachineIds(organizationIds)).values().stream()
                .distinct()
                .sorted()
                .toList();
    }

    private List<String> windowsMachineIds(Collection<String> organizationIds) {
        return machineRepository.findByStatusInAndOsTypeAndOrganizationIdIn(IN_ORGANIZATION, OsType.WINDOWS,
                        organizationIds)
                .stream()
                .map(MachineIdView::getMachineId)
                .toList();
    }

    private static WindowsDiskEncryption view(WindowsDiskEncryptionSettings settings, List<String> organizationIds) {
        return WindowsDiskEncryption.builder()
                .organizationIds(List.copyOf(organizationIds))
                .updatedAt(settings.getUpdatedAt())
                .updatedBy(settings.getUpdatedBy())
                .build();
    }

}
