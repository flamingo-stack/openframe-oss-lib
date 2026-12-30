package com.openframe.management.service;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.FleetHostDeletion;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.mdm.FleetHostDeletionRepository;
import com.openframe.data.repository.device.mdm.PendingHostMdmStateRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.sdk.fleetmdm.model.Host;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static org.springframework.util.StringUtils.hasText;

/**
 * Deletes the Fleet host of a deleted or wiped Windows device once Fleet has not heard from it for the configured
 * delay, so a fleetd that still runs is not enrolled again as a new host.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "openframe.fleet-mdm.host-deletion.enabled", havingValue = "true")
public class FleetHostDeletionService {

    private static final String COUNTER = "openframe.fleet_mdm.host_deletion";
    private static final String TAG_RESULT = "result";

    private final FleetHostDeletionRepository deletions;
    private final PendingHostMdmStateRepository pendingStates;
    private final MachineRepository machines;
    private final ToolConnectionRepository toolConnections;
    private final TenantIdProvider tenantIdProvider;
    private final MeterRegistry meterRegistry;
    @Value("${openframe.fleet-mdm.host-deletion.delay}")
    private final Duration delay;
    @Value("${openframe.fleet-mdm.host-deletion.retry-after}")
    private final Duration retryAfter;
    @Value("${openframe.fleet-mdm.host-deletion.max-attempts}")
    private final int maxAttempts;
    @Value("${openframe.fleet-mdm.host-deletion.batch-size}")
    private final int batchSize;

    public void deleteDueHosts(IntegratedTool tool) {
        if (!FleetApiKeyResolver.hasApiToken(tool) || !tenantIdProvider.isTenantRegistered()) {
            return;
        }
        String tenantId = tenantIdProvider.getTenantId();
        Instant now = Instant.now();
        List<FleetHostDeletion> due = deletions.findDue(tenantId, now.minus(delay), now, batchSize);
        if (due.isEmpty()) {
            return;
        }
        FleetMdmClient fleet = newClient(FleetApiKeyResolver.apiUrlOf(tool), FleetApiKeyResolver.apiTokenOf(tool),
                tenantId);
        due.forEach(deletion -> process(fleet, deletion, now));
    }

    FleetMdmClient newClient(String apiUrl, String apiToken, String tenantId) {
        return new FleetMdmClient(apiUrl, apiToken, tenantId);
    }

    private void process(FleetMdmClient fleet, FleetHostDeletion deletion, Instant now) {
        if (shouldKeepHost(deletion)) {
            log.info("Fleet host {} is kept: machine {} of tenantId={} is no longer deleted or wiped, or another machine "
                    + "uses the host", deletion.getFleetHostId(), deletion.getMachineId(), deletion.getTenantId());
            deletions.remove(deletion);
            count("kept");
            return;
        }
        try {
            deleteIfSilent(fleet, deletion, now);
        } catch (FleetMdmException failure) {
            log.warn("Could not delete Fleet host {} of machine {}: {}", deletion.getFleetHostId(),
                    deletion.getMachineId(), failure.getMessage());
            postpone(deletion, now, "failed");
        }
    }

    private void deleteIfSilent(FleetMdmClient fleet, FleetHostDeletion deletion, Instant now) {
        long hostId = deletion.getFleetHostId();
        Host host = fleet.getHostById(hostId);
        if (host != null && seenSince(host, now.minus(delay))) {
            log.info("Fleet host {} of machine {} still checks in; deletion waits", hostId,
                    deletion.getMachineId());
            deletions.waitUntil(deletion, now.plus(retryAfter));
            count("still_seen");
            return;
        }
        boolean deleted = host != null && fleet.deleteHost(hostId);
        pendingStates.removeHost(deletion.getTenantId(), hostId);
        deletions.remove(deletion);
        log.info("Fleet host {} of machine {} tenantId={} {}", hostId, deletion.getMachineId(),
                deletion.getTenantId(), deleted ? "deleted" : "was already gone");
        count(deleted ? "deleted" : "gone");
    }

    private void postpone(FleetHostDeletion deletion, Instant now, String reason) {
        if (deletion.getAttempts() + 1 >= maxAttempts) {
            log.error("Gave up deleting Fleet host {} of machine {} tenantId={} after {} attempts ({}); "
                            + "the host stays in Fleet", deletion.getFleetHostId(), deletion.getMachineId(),
                    deletion.getTenantId(), maxAttempts, reason);
            deletions.remove(deletion);
            count("abandoned");
            return;
        }
        deletions.retryAt(deletion, now.plus(retryAfter));
        count(reason);
    }

    private boolean shouldKeepHost(FleetHostDeletion deletion) {
        return !isMachineStillGone(deletion) || isUsedByAnotherMachine(deletion);
    }

    private boolean isMachineStillGone(FleetHostDeletion deletion) {
        Optional<Machine> machine = machines.findByMachineId(deletion.getMachineId());
        return machine.isEmpty() || machine
                .filter(found -> Objects.equals(found.getTenantId(), deletion.getTenantId()))
                .filter(found -> found.getStatus() == DeviceStatus.DELETED || found.isWiped())
                .filter(found -> Objects.equals(found.getEnrollmentId(), deletion.getEnrollmentId()))
                .isPresent();
    }

    private boolean isUsedByAnotherMachine(FleetHostDeletion deletion) {
        String hostId = String.valueOf(deletion.getFleetHostId());
        return toolConnections.findFirstOnPrimaryByTenantIdAndToolTypeAndAgentToolIdOrderByConnectedAtDesc(
                        deletion.getTenantId(), ToolType.FLEET_MDM, hostId)
                .filter(connection -> connection.getStatus() == ConnectionStatus.CONNECTED)
                .filter(connection -> !Objects.equals(connection.getMachineId(), deletion.getMachineId()))
                .isPresent();
    }

    private static boolean seenSince(Host host, Instant since) {
        String seenTime = host.getSeenTime();
        if (!hasText(seenTime)) {
            return false;
        }
        try {
            return OffsetDateTime.parse(seenTime).toInstant().isAfter(since);
        } catch (DateTimeParseException unreadable) {
            return true;
        }
    }

    private void count(String result) {
        meterRegistry.counter(COUNTER, TAG_RESULT, result).increment();
    }
}
