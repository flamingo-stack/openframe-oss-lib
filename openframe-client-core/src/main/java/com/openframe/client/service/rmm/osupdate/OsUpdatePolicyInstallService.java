package com.openframe.client.service.rmm.osupdate;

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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// Auto-update: the devices of every enabled policy whose install window is open get the updates that wait on them,
// the ones released at least daysAfterRelease ago, with the moment they may start installing before. A failed update
// is sent again only by the technician's Retry.
@Slf4j
@Service
@ConditionalOnProperty(name = {"openframe.rmm.os-update.enabled", "spring.cloud.stream.enabled"}, havingValue = "true")
public class OsUpdatePolicyInstallService {

    static final int PAGE_SIZE = 500;
    private static final Limit PAGE_LIMIT = Limit.of(PAGE_SIZE);

    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final MachineRepository machineRepository;
    private final OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    private final OsUpdateInstallWindowChecker osUpdateInstallWindowChecker;
    private final OsUpdateInstallDispatchService osUpdateInstallDispatchService;
    private final TenantIdProvider tenantIdProvider;

    // Kept free at the end of an install window: the device starts its last batch of installs no later than that.
    private final Duration startMargin;

    // WARNING: the margin is annotated here and not on its field: a field annotation is also applied to a mock of
    // this service in a context without Spring Boot's conversions, which cannot read a Duration.
    public OsUpdatePolicyInstallService(
            OsUpdatePolicyRepository osUpdatePolicyRepository,
            DeviceOsStateRepository deviceOsStateRepository,
            MachineRepository machineRepository,
            OsUpdateOnDeviceRepository osUpdateOnDeviceRepository,
            OsUpdateInstallWindowChecker osUpdateInstallWindowChecker,
            OsUpdateInstallDispatchService osUpdateInstallDispatchService,
            TenantIdProvider tenantIdProvider,
            @Value("${openframe.rmm.os-update.auto-update.start-margin:PT1H}") Duration startMargin) {
        this.osUpdatePolicyRepository = osUpdatePolicyRepository;
        this.deviceOsStateRepository = deviceOsStateRepository;
        this.machineRepository = machineRepository;
        this.osUpdateOnDeviceRepository = osUpdateOnDeviceRepository;
        this.osUpdateInstallWindowChecker = osUpdateInstallWindowChecker;
        this.osUpdateInstallDispatchService = osUpdateInstallDispatchService;
        this.tenantIdProvider = tenantIdProvider;
        this.startMargin = startMargin;
    }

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
            return sendDueInstallsOfPolicy(osUpdatePolicy, now);
        } catch (Exception e) {
            String osUpdatePolicyId = osUpdatePolicy.getId();
            log.error("OS update auto-update of policy {} failed", osUpdatePolicyId, e);
            return 0;
        }
    }

    private int sendDueInstallsOfPolicy(OsUpdatePolicy osUpdatePolicy, Instant now) {
        String osUpdatePolicyId = osUpdatePolicy.getId();
        List<DeviceOsState> page =
                deviceOsStateRepository.findByOsUpdatePolicyIdOrderByIdAsc(osUpdatePolicyId, PAGE_LIMIT);
        int sentCount = sendDueInstallsOfPage(osUpdatePolicy, page, now);
        while (page.size() == PAGE_SIZE) {
            String lastId = page.getLast().getId();
            page = deviceOsStateRepository.findByOsUpdatePolicyIdAndIdGreaterThanOrderByIdAsc(
                    osUpdatePolicyId, lastId, PAGE_LIMIT);
            sentCount += sendDueInstallsOfPage(osUpdatePolicy, page, now);
        }
        return sentCount;
    }

    private int sendDueInstallsOfPage(OsUpdatePolicy osUpdatePolicy, List<DeviceOsState> page, Instant now) {
        List<String> machineIds = page.stream()
                .map(DeviceOsState::getMachineId)
                .toList();
        OsUpdateInstallWindow installWindow = osUpdatePolicy.getInstallWindow();
        Map<String, Instant> startBeforeByMachineId = findStartBeforeByMachineId(machineIds, installWindow, now);
        Set<String> openWindowMachineIds = startBeforeByMachineId.keySet();
        List<String> inWindowMachineIds = installWindow == null
                ? machineIds
                : List.copyOf(openWindowMachineIds);
        if (inWindowMachineIds.isEmpty()) {
            return 0;
        }
        List<OsUpdateOnDevice> notInstalled = osUpdateOnDeviceRepository
                .findByMachineIdInAndStatus(inWindowMachineIds, OsUpdateOnDeviceStatus.NOT_INSTALLED);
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
        String requestId = osUpdateInstallDispatch.getRequestId();
        String osUpdatePolicyId = osUpdatePolicy.getId();
        int deviceCount = osUpdateInstallDispatch.getDeviceCount();
        log.info("Sent OS update auto-update requestId={} policy={} devices={}",
                requestId, osUpdatePolicyId, deviceCount);
        return deviceCount;
    }

    // The last moment each device whose window is open may start installing: the end of its window less the
    // margin. A device with less than the margin left in its window is absent. installWindow null = empty: every
    // device installs now.
    private Map<String, Instant> findStartBeforeByMachineId(List<String> machineIds,
                                                            OsUpdateInstallWindow installWindow, Instant now) {
        if (installWindow == null) {
            return Map.of();
        }
        List<Machine> machines = machineRepository.findByMachineIdIn(machineIds);
        Map<String, Instant> startBeforeByMachineId = new HashMap<>();
        for (Machine machine : machines) {
            String timezone = machine.getTimezone();
            Instant windowEnd = osUpdateInstallWindowChecker.findOpenWindowEnd(installWindow, timezone, now);
            Instant startBefore = windowEnd == null ? null : windowEnd.minus(startMargin);
            if (startBefore != null && now.isBefore(startBefore)) {
                startBeforeByMachineId.put(machine.getMachineId(), startBefore);
            }
        }
        return startBeforeByMachineId;
    }
}
