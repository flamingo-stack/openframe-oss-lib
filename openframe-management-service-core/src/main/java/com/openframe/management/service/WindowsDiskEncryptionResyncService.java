package com.openframe.management.service;

import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings.Resync;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.WindowsDiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.FleetMdmClient.DiskEncryptionHosts;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import io.micrometer.core.instrument.MeterRegistry;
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

    private static final String RESYNC_COUNTER = "openframe.fleet_mdm.disk_encryption.resync";
    private static final String TAG_RESULT = "result";

    private final WindowsDiskEncryptionSettingsRepository settingsRepository;
    private final WindowsDiskEncryptionHosts windowsDiskEncryptionHosts;
    private final TenantIdProvider tenantIdProvider;
    private final MeterRegistry meterRegistry;
    private final long maxLift;
    private final Duration fullResyncAfter;

    public WindowsDiskEncryptionResyncService(
            WindowsDiskEncryptionSettingsRepository settingsRepository,
            WindowsDiskEncryptionHosts windowsDiskEncryptionHosts,
            TenantIdProvider tenantIdProvider,
            MeterRegistry meterRegistry,
            @Value("${openframe.fleet-mdm.disk-encryption-resync.max-lift}") long maxLift,
            @Value("${openframe.fleet-mdm.disk-encryption-resync.full-resync-after}") Duration fullResyncAfter) {
        this.settingsRepository = settingsRepository;
        this.windowsDiskEncryptionHosts = windowsDiskEncryptionHosts;
        this.tenantIdProvider = tenantIdProvider;
        this.meterRegistry = meterRegistry;
        this.maxLift = maxLift;
        this.fullResyncAfter = fullResyncAfter;
    }

    public void resyncIfNeeded(IntegratedTool tool) {
        FleetApiKeyResolver.apiTokenOf(tool)
                .filter(apiToken -> tenantIdProvider.isTenantRegistered())
                .ifPresent(apiToken -> settingsRepository.findFirstBy()
                        .ifPresent(settings -> resync(tool, apiToken, settings)));
    }

    private void resync(IntegratedTool tool, String apiToken, WindowsDiskEncryptionSettings settings) {
        List<Long> hostIds = windowsDiskEncryptionHosts.fleetHostIds(settings.getOrganizationIds());
        String digest = digestOf(hostIds);
        if (isRecent(settings.getAppliedResync(), settings, digest)
                || isRecent(settings.getRefusedResync(), settings, digest)) {
            return;
        }
        nextGeneration(settings).ifPresent(claimed -> applyInFleet(tool, apiToken, claimed, hostIds, digest));
    }

    private void applyInFleet(IntegratedTool tool, String apiToken, WindowsDiskEncryptionSettings claimed,
                              List<Long> hostIds, String digest) {
        FleetMdmClient fleet = newClient(FleetApiKeyResolver.apiUrlOf(tool), apiToken, tenantIdProvider.getTenantId());
        if (replace(fleet, claimed, hostIds, digest)) {
            claimed.setAppliedResync(resyncOf(claimed, digest));
            save(claimed);
        }
    }

    FleetMdmClient newClient(String apiUrl, String apiToken, String tenantId) {
        return new FleetMdmClient(apiUrl, apiToken, tenantId);
    }

    private boolean isRecent(Resync resync, WindowsDiskEncryptionSettings settings, String digest) {
        return resync != null
                && digest.equals(resync.getHostIdsDigest())
                && resync.getGeneration() == settings.getGeneration()
                && resync.getAt().plus(fullResyncAfter).isAfter(Instant.now());
    }

    private Optional<WindowsDiskEncryptionSettings> nextGeneration(WindowsDiskEncryptionSettings settings) {
        settings.setGeneration(settings.getGeneration() + 1);
        return save(settings);
    }

    private boolean replace(FleetMdmClient fleet, WindowsDiskEncryptionSettings settings, List<Long> hostIds,
                            String digest) {
        try {
            DiskEncryptionHosts replaced = fleet.replaceHostDiskEncryption(hostIds, settings.getGeneration(), maxLift);
            log.info("Disk encryption resync generation {}: {} hosts required in Fleet, {} added, {} lifted",
                    settings.getGeneration(), replaced.hosts(), replaced.added(), replaced.lifted());
            count("applied");
            return true;
        } catch (FleetMdmApiException failure) {
            if (failure.getStatusCode() == HttpStatus.CONFLICT.value()) {
                log.info("Fleet already applied a newer disk encryption save than resync generation {}",
                        settings.getGeneration());
                count("stale");
                return false;
            }
            if (failure.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY.value()) {
                log.warn("Fleet refused disk encryption resync generation {} with {} hosts (max lift {}): {}; the same "
                                + "set is not sent again for {}", settings.getGeneration(), hostIds.size(), maxLift,
                        failure.getReason(), fullResyncAfter);
                count("refused");
                settings.setRefusedResync(resyncOf(settings, digest));
                save(settings);
                return false;
            }
            throw failure;
        }
    }

    private Resync resyncOf(WindowsDiskEncryptionSettings settings, String digest) {
        return new Resync(digest, settings.getGeneration(), Instant.now());
    }

    private void count(String result) {
        meterRegistry.counter(RESYNC_COUNTER, TAG_RESULT, result).increment();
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
