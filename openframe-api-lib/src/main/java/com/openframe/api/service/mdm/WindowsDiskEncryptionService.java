package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.WindowsDiskEncryption;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.InternalException;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.WindowsDiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.FleetMdmClient.DiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.security.access.CallerCustomers;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.openframe.data.document.audit.AuditAction.DISK_ENCRYPTION_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_IDS;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class WindowsDiskEncryptionService {

    static final String CHANGED_MEANWHILE = "The disk encryption settings changed while you were saving. Reload them and try again.";
    static final String FLEET_AHEAD = "Fleet holds newer disk encryption settings than OpenFrame saved. Contact support.";
    private static final String ORGANIZATION_IDS_NOT_IN_CHANGES = "(#result == null ? #organizationIds : null)"
            + " ?: (#result?.generation == 1 ? #result.organizationIds : null)";

    private final WindowsDiskEncryptionSettingsRepository settingsRepository;
    private final DiskEncryptionOrganizations diskEncryptionOrganizations;
    private final WindowsDiskEncryptionHosts windowsDiskEncryptionHosts;
    private final FleetMdmClientProvider fleetMdmClientProvider;
    private final TenantIdProvider tenantIdProvider;
    private final WindowsDiskEncryptionDevices windowsDiskEncryptionDevices;

    public WindowsDiskEncryption getWindowsDiskEncryption() {
        WindowsDiskEncryptionSettings settings = settingsRepository.findFirstBy()
                .orElseGet(WindowsDiskEncryptionSettings::new);
        List<String> organizationIds = diskEncryptionOrganizations.notDeleted(settings.getOrganizationIds());
        return view(settings, organizationIds);
    }

    @Audited(action = DISK_ENCRYPTION_UPDATE, storeIfUnchanged = true,
            details = @AuditDetail(key = ORGANIZATION_IDS, value = ORGANIZATION_IDS_NOT_IN_CHANGES))
    public WindowsDiskEncryption updateWindowsDiskEncryption(@NotNull List<String> organizationIds, @NotBlank String updatedBy) {
        refuseBlank(organizationIds);
        WindowsDiskEncryptionSettings settings = settingsRepository.findFirstBy().orElseGet(this::newSettings);
        return update(settings, organizationIds, updatedBy);
    }

    @Audited(action = DISK_ENCRYPTION_UPDATE, storeIfUnchanged = true,
            details = @AuditDetail(key = ORGANIZATION_IDS, value = ORGANIZATION_IDS_NOT_IN_CHANGES))
    public WindowsDiskEncryption updateWindowsDiskEncryption(@NotNull List<String> organizationIds, @NotBlank String updatedBy,
                                                             long expectedGeneration) {
        refuseBlank(organizationIds);
        WindowsDiskEncryptionSettings settings = settingsRepository.findFirstBy().orElseGet(this::newSettings);
        boolean changedMeanwhile = settings.getGeneration() != expectedGeneration;
        if (changedMeanwhile) {
            throw new ConflictException(CHANGED_MEANWHILE);
        }
        return update(settings, organizationIds, updatedBy);
    }

    private WindowsDiskEncryption update(WindowsDiskEncryptionSettings settings, List<String> organizationIds, String updatedBy) {
        Optional<Set<String>> scope = CallerCustomers.restriction();
        Set<String> required = scope
                .map(customers -> requiredKeepingOtherCustomers(organizationIds, settings.getOrganizationIds(), customers))
                .orElseGet(() -> diskEncryptionOrganizations.required(organizationIds, settings.getOrganizationIds()));
        FleetMdmClient fleet = fleetMdmClientProvider.client();
        WindowsDiskEncryptionSettings saved = store(settings, required, updatedBy);
        // Fleet replaces its whole host list, so the hosts of every required customer are looked up, not only the
        // caller's: a limited caller's view would otherwise lift the other customers' hosts
        List<Long> hostIds = scope.isPresent()
                ? CallerCustomers.asSystem(() -> windowsDiskEncryptionHosts.fleetHostIds(required))
                : windowsDiskEncryptionHosts.fleetHostIds(required);
        if (!applyInFleet(fleet, saved, hostIds)) {
            refuseFleetAhead(saved.getGeneration());
            return getWindowsDiskEncryption();
        }
        List<String> shown = scope.map(customers -> saved.getOrganizationIds().stream().filter(customers::contains).toList())
                .orElseGet(saved::getOrganizationIds);
        return view(saved, shown);
    }

    /**
     * The customers that require encryption after a caller limited to some customers saves: their choice for their
     * own customers, and every other customer's saved requirement kept as it was, since they can neither see nor
     * change it.
     */
    private Set<String> requiredKeepingOtherCustomers(List<String> organizationIds, List<String> savedIds,
                                                      Set<String> customers) {
        List<String> savedOutside = savedIds.stream().filter(id -> !customers.contains(id)).toList();
        List<String> savedInside = savedIds.stream().filter(customers::contains).toList();
        Set<String> required = new LinkedHashSet<>(diskEncryptionOrganizations.required(organizationIds, savedInside));
        required.addAll(savedOutside);
        return required;
    }

    private WindowsDiskEncryptionSettings store(WindowsDiskEncryptionSettings settings, Set<String> required, String updatedBy) {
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
            DiskEncryptionHosts replaced = fleet.replaceHostDiskEncryption(hostIds, saved.getGeneration());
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

    private void refuseFleetAhead(long sentGeneration) {
        long savedGeneration = settingsRepository.findFirstBy()
                .map(WindowsDiskEncryptionSettings::getGeneration)
                .orElse(0L);
        if (savedGeneration <= sentGeneration) {
            log.warn("Fleet refused disk encryption generation {} as stale while OpenFrame's newest is {}",
                    sentGeneration, savedGeneration);
            throw new InternalException(FLEET_AHEAD);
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

    private WindowsDiskEncryption view(WindowsDiskEncryptionSettings settings, List<String> organizationIds) {
        Map<DiskEncryptionState, Integer> counts = windowsDiskEncryptionDevices.countByState(organizationIds);
        return WindowsDiskEncryption.builder()
                .organizationIds(List.copyOf(organizationIds))
                .encrypted(counts.get(DiskEncryptionState.ENCRYPTED))
                .encrypting(counts.get(DiskEncryptionState.ENCRYPTING))
                .verifying(counts.get(DiskEncryptionState.VERIFYING))
                .pending(counts.get(DiskEncryptionState.PENDING))
                .failed(counts.get(DiskEncryptionState.FAILED))
                .updatedAt(settings.getUpdatedAt())
                .updatedBy(settings.getUpdatedBy())
                .generation(settings.getGeneration())
                .build();
    }

}
