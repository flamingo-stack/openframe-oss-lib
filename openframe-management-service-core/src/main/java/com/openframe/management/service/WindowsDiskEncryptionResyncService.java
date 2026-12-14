package com.openframe.management.service;

import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.WindowsDiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.FleetMdmClient.DiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

@Slf4j
@Service
@ConditionalOnProperty(name = "openframe.fleet-mdm.disk-encryption-resync.enabled", havingValue = "true")
public class WindowsDiskEncryptionResyncService {

    private final WindowsDiskEncryptionSettingsRepository settingsRepository;
    private final WindowsDiskEncryptionHosts windowsDiskEncryptionHosts;
    private final TenantIdProvider tenantIdProvider;
    private final long maxLift;
    private final Duration fullResyncAfter;

    public WindowsDiskEncryptionResyncService(
            WindowsDiskEncryptionSettingsRepository settingsRepository,
            WindowsDiskEncryptionHosts windowsDiskEncryptionHosts,
            TenantIdProvider tenantIdProvider,
            @Value("${openframe.fleet-mdm.disk-encryption-resync.max-lift}") long maxLift,
            @Value("${openframe.fleet-mdm.disk-encryption-resync.full-resync-after}") Duration fullResyncAfter) {
        this.settingsRepository = settingsRepository;
        this.windowsDiskEncryptionHosts = windowsDiskEncryptionHosts;
        this.tenantIdProvider = tenantIdProvider;
        this.maxLift = maxLift;
        this.fullResyncAfter = fullResyncAfter;
    }

    public void resyncIfNeeded(IntegratedTool tool) {
        Optional<String> apiToken = FleetApiKeyResolver.apiTokenOf(tool);
        if (apiToken.isEmpty() || !tenantIdProvider.isTenantRegistered()) {
            return;
        }
        Optional<WindowsDiskEncryptionSettings> saved = settingsRepository.findFirstBy();
        if (saved.isEmpty()) {
            return;
        }
        WindowsDiskEncryptionSettings settings = saved.get();
        List<Long> hostIds = windowsDiskEncryptionHosts.fleetHostIds(settings.getOrganizationIds());
        String digest = digestOf(hostIds);
        if (isApplied(settings, digest)) {
            return;
        }
        Optional<WindowsDiskEncryptionSettings> claimed = nextGeneration(settings);
        if (claimed.isEmpty()) {
            return;
        }
        FleetMdmClient fleet = newClient(FleetApiKeyResolver.apiUrlOf(tool), apiToken.get(),
                tenantIdProvider.getTenantId());
        if (replace(fleet, claimed.get(), hostIds)) {
            markApplied(claimed.get(), digest);
        }
    }

    FleetMdmClient newClient(String apiUrl, String apiToken, String tenantId) {
        return new FleetMdmClient(apiUrl, apiToken, tenantId);
    }

    private boolean isApplied(WindowsDiskEncryptionSettings settings, String digest) {
        return digest.equals(settings.getAppliedHostIdsDigest())
                && settings.getAppliedGeneration() == settings.getGeneration()
                && settings.getAppliedAt() != null
                && settings.getAppliedAt().plus(fullResyncAfter).isAfter(Instant.now());
    }

    private Optional<WindowsDiskEncryptionSettings> nextGeneration(WindowsDiskEncryptionSettings settings) {
        settings.setGeneration(settings.getGeneration() + 1);
        return save(settings);
    }

    private boolean replace(FleetMdmClient fleet, WindowsDiskEncryptionSettings settings, List<Long> hostIds) {
        try {
            DiskEncryptionHosts replaced = fleet.replaceHostDiskEncryption(hostIds, settings.getGeneration(), maxLift);
            log.info("Disk encryption resync generation {}: {} hosts required in Fleet, {} added, {} lifted",
                    settings.getGeneration(), replaced.hosts(), replaced.added(), replaced.lifted());
            return true;
        } catch (FleetMdmApiException failure) {
            if (failure.getStatusCode() == HttpStatus.CONFLICT.value()) {
                log.info("Fleet already applied a newer disk encryption save than resync generation {}",
                        settings.getGeneration());
                return false;
            }
            if (failure.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY.value()) {
                log.warn("Fleet refused disk encryption resync generation {} with {} hosts (max lift {}): {}",
                        settings.getGeneration(), hostIds.size(), maxLift, failure.getReason());
                return false;
            }
            throw failure;
        }
    }

    private void markApplied(WindowsDiskEncryptionSettings settings, String digest) {
        settings.setAppliedHostIdsDigest(digest);
        settings.setAppliedGeneration(settings.getGeneration());
        settings.setAppliedAt(Instant.now());
        save(settings);
    }

    private Optional<WindowsDiskEncryptionSettings> save(WindowsDiskEncryptionSettings settings) {
        try {
            return Optional.of(settingsRepository.save(settings));
        } catch (OptimisticLockingFailureException | DuplicateKeyException changedMeanwhile) {
            log.info("Disk encryption settings changed during the resync; the next run reads them again");
            return Optional.empty();
        }
    }

    static String digestOf(List<Long> hostIds) {
        String joined = hostIds.stream().map(Objects::toString).collect(Collectors.joining(","));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(joined.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("SHA-256 is not available", missing);
        }
    }
}
