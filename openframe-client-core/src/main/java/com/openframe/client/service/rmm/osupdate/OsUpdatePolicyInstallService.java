package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.metrics.OsUpdateJob;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.nats.osupdate.OsUpdateInstallDispatch;
import com.openframe.data.nats.osupdate.OsUpdateInstallDispatchService;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateIdentifiersOfMachine;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

// Auto-update: the devices of every enabled policy whose install window is open get the updates that wait on them,
// the ones released at least daysAfterRelease ago, with the moment they may start installing before. A failed update
// is sent again only by the technician's Retry.
@Slf4j
@Service
@ConditionalOnProperty(name = {"openframe.rmm.os-update.enabled", "spring.cloud.stream.enabled"}, havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyInstallService {

    static final int PAGE_SIZE = 500;
    private static final Limit PAGE_LIMIT = Limit.of(PAGE_SIZE);

    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final MachineRepository machineRepository;
    private final OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    private final OsUpdateInstallWindowService osUpdateInstallWindowService;
    private final OsUpdateInstallDispatchService osUpdateInstallDispatchService;
    private final TenantIdProvider tenantIdProvider;
    private final OsUpdateInstallMetrics osUpdateInstallMetrics;

    // The number of devices a command was sent to.
    // WARNING: a policy that fails is skipped, not the run: the other policies still send.
    public int sendDueInstalls(Instant now) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdatePolicy> osUpdatePolicies = osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(tenantId);
        int sentCount = 0;
        for (OsUpdatePolicy osUpdatePolicy : osUpdatePolicies) {
            if (osUpdatePolicy.isEnabled()) {
                sentCount += sendDueInstallsOfPolicySafely(osUpdatePolicy, now);
            }
        }
        return sentCount;
    }

    private int sendDueInstallsOfPolicySafely(OsUpdatePolicy osUpdatePolicy, Instant now) {
        try {
            return osUpdateInstallMetrics.timeJob(
                    OsUpdateJob.AUTO_UPDATE_POLICY, () -> sendDueInstallsOfPolicy(osUpdatePolicy, now));
        } catch (Exception e) {
            String osUpdatePolicyId = osUpdatePolicy.getId();
            log.error("OS update auto-update of policy {} failed", osUpdatePolicyId, e);
            return 0;
        }
    }

    private int sendDueInstallsOfPolicy(OsUpdatePolicy osUpdatePolicy, Instant now) {
        String osUpdatePolicyId = osUpdatePolicy.getId();
        List<DeviceOsState> page = deviceOsStateRepository
                .findByOsUpdatePolicyIdAndOsUpdateInstallTrueOrderByIdAsc(osUpdatePolicyId, PAGE_LIMIT);
        int sentCount = sendDueInstallsOfPage(osUpdatePolicy, page, now);
        while (page.size() == PAGE_SIZE) {
            String lastId = page.getLast().getId();
            page = deviceOsStateRepository.findByOsUpdatePolicyIdAndOsUpdateInstallTrueAndIdGreaterThanOrderByIdAsc(
                    osUpdatePolicyId, lastId, PAGE_LIMIT);
            sentCount += sendDueInstallsOfPage(osUpdatePolicy, page, now);
        }
        return sentCount;
    }

    // A policy without a window installs any time: every device of the page, no startBefore.
    private int sendDueInstallsOfPage(OsUpdatePolicy osUpdatePolicy, List<DeviceOsState> page, Instant now) {
        List<String> machineIds = page.stream()
                .map(DeviceOsState::getMachineId)
                .toList();
        OsUpdateInstallWindow installWindow = osUpdatePolicy.getInstallWindow();
        if (installWindow == null) {
            Map<String, Instant> noStartBefore = Map.of();
            return sendDueInstalls(osUpdatePolicy, machineIds, noStartBefore, now);
        }
        Map<String, Instant> startBeforeByMachineId = findStartBeforeByMachineId(machineIds, installWindow, now);
        List<String> inWindowMachineIds = List.copyOf(startBeforeByMachineId.keySet());
        return sendDueInstalls(osUpdatePolicy, inWindowMachineIds, startBeforeByMachineId, now);
    }

    private int sendDueInstalls(OsUpdatePolicy osUpdatePolicy, List<String> machineIds,
                                Map<String, Instant> startBeforeByMachineId, Instant now) {
        if (machineIds.isEmpty()) {
            return 0;
        }
        List<OsUpdateOnDevice> notInstalled = osUpdateOnDeviceRepository
                .findByMachineIdInAndStatus(machineIds, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        List<OsUpdateIdentifiersOfMachine> waiting =
                osUpdateInstallDispatchService.toIdentifiersOfMachines(notInstalled);
        Duration daysAfterRelease = Duration.ofDays(osUpdatePolicy.getDaysAfterRelease());
        Instant releasedBefore = now.minus(daysAfterRelease);
        List<OsUpdateIdentifiersOfMachine> sendable =
                osUpdateInstallDispatchService.findSendableOfPolicy(waiting, releasedBefore);
        if (sendable.isEmpty()) {
            return 0;
        }
        OsUpdateInstallDispatch osUpdateInstallDispatch =
                osUpdateInstallDispatchService.dispatchOfPolicy(sendable, osUpdatePolicy, startBeforeByMachineId);
        List<OsUpdateOnDevice> sent = findNamedBy(sendable, notInstalled);
        osUpdateInstallMetrics.recordSentByPolicy(sent);
        String requestId = osUpdateInstallDispatch.getRequestId();
        String osUpdatePolicyId = osUpdatePolicy.getId();
        int deviceCount = osUpdateInstallDispatch.getDeviceCount();
        log.info("Sent OS update auto-update requestId={} policy={} devices={}",
                requestId, osUpdatePolicyId, deviceCount);
        return deviceCount;
    }

    private static List<OsUpdateOnDevice> findNamedBy(List<OsUpdateIdentifiersOfMachine> sendable,
                                                      List<OsUpdateOnDevice> osUpdateOnDevices) {
        Map<String, List<String>> identifiersByMachineId = sendable.stream()
                .collect(Collectors.toMap(OsUpdateIdentifiersOfMachine::getMachineId,
                        OsUpdateIdentifiersOfMachine::getIdentifiers));
        return osUpdateOnDevices.stream()
                .filter(osUpdateOnDevice -> identifiersByMachineId
                        .getOrDefault(osUpdateOnDevice.getMachineId(), List.of())
                        .contains(osUpdateOnDevice.getIdentifier()))
                .toList();
    }

    // The end of the open window of each device: the last moment it may start installing. A device whose window
    // is closed is absent.
    private Map<String, Instant> findStartBeforeByMachineId(List<String> machineIds,
                                                            OsUpdateInstallWindow installWindow, Instant now) {
        List<Machine> machines = machineRepository.findByMachineIdIn(machineIds);
        Map<String, Instant> startBeforeByMachineId = new HashMap<>();
        for (Machine machine : machines) {
            String timezone = machine.getTimezone();
            osUpdateInstallWindowService.findOpenWindowEnd(installWindow, timezone, now)
                    .ifPresent(windowEnd -> startBeforeByMachineId.put(machine.getMachineId(), windowEnd));
        }
        return startBeforeByMachineId;
    }
}
