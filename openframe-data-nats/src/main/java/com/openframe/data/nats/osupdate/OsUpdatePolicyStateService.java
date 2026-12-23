package com.openframe.data.nats.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.nats.delivery.OsUpdatePolicyStateDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.dispatch.DeliveryHandOffFailedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

// Tells the agent whether an enabled policy updates its device: without one Windows keeps updating itself.
@Slf4j
@Service
@RequiredArgsConstructor
public class OsUpdatePolicyStateService {

    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final DeliveryRouter deliveryRouter;
    private final TenantIdProvider tenantIdProvider;

    // The policy of these devices changed.
    // WARNING: only after the policy and the devices are saved: the state is computed from what is stored. It is sent
    // even when the agent reported the same one: another state may still be on its way to the device.
    public void sendToDevices(Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return;
        }
        String tenantId = tenantIdProvider.getTenantId();
        List<DeviceOsState> deviceOsStates =
                deviceOsStateRepository.findByTenantIdAndMachineIdIn(tenantId, machineIds).stream()
                        .filter(OsUpdatePolicyStateService::isPolicyStateReported)
                        .toList();
        if (deviceOsStates.isEmpty()) {
            return;
        }
        Set<String> enabledOsUpdatePolicyIds = findEnabledOsUpdatePolicyIds(tenantId);
        List<OsUpdatePolicyStateDeliverySeed> seeds = deviceOsStates.stream()
                .map(deviceOsState -> toSeed(deviceOsState, enabledOsUpdatePolicyIds))
                .toList();
        send(seeds);
    }

    // The agent reported another state than the device has: it was updated or installed again, a state never reached
    // it, or the device joined a policy with this report.
    public void sendIfReportedStateDiffers(DeviceOsState reportedState) {
        if (!isPolicyStateReported(reportedState)) {
            return;
        }
        Set<String> enabledOsUpdatePolicyIds = findEnabledOsUpdatePolicyIds(reportedState.getTenantId());
        OsUpdatePolicyStateDeliverySeed seed = toSeed(reportedState, enabledOsUpdatePolicyIds);
        if (seed.isAutoUpdateByPolicy() != reportedState.getAutoUpdateByPolicy()) {
            send(List.of(seed));
        }
    }

    // An agent that does not report the state does not know it: it gets none until it is updated.
    private static boolean isPolicyStateReported(DeviceOsState deviceOsState) {
        return deviceOsState.getAutoUpdateByPolicy() != null;
    }

    private static OsUpdatePolicyStateDeliverySeed toSeed(DeviceOsState deviceOsState,
                                                          Set<String> enabledOsUpdatePolicyIds) {
        boolean autoUpdateByPolicy = isOfAnEnabledPolicy(deviceOsState, enabledOsUpdatePolicyIds);
        return new OsUpdatePolicyStateDeliverySeed(deviceOsState.getMachineId(), autoUpdateByPolicy);
    }

    private static boolean isOfAnEnabledPolicy(DeviceOsState deviceOsState, Set<String> enabledOsUpdatePolicyIds) {
        String osUpdatePolicyId = deviceOsState.getOsUpdatePolicyId();
        return osUpdatePolicyId != null && enabledOsUpdatePolicyIds.contains(osUpdatePolicyId);
    }

    private Set<String> findEnabledOsUpdatePolicyIds(String tenantId) {
        return osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(tenantId).stream()
                .filter(OsUpdatePolicy::isEnabled)
                .map(OsUpdatePolicy::getId)
                .collect(Collectors.toSet());
    }

    // The change of the policy is saved already, so a failed hand-off does not fail it: the next report of each
    // device sends the state again.
    private void send(List<OsUpdatePolicyStateDeliverySeed> seeds) {
        try {
            deliveryRouter.dispatchAll(seeds);
        } catch (DeliveryHandOffFailedException handOffFailed) {
            log.error("OS update policy state not sent to all of {} devices", seeds.size(), handOffFailed);
        }
    }
}
