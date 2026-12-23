package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdatePolicyDeviceChecker {

    // WARNING: the one rule of which machine is gone for OS update policies: the counts, the assignable devices query
    // (by the ids of the machines in these statuses) and the save of a policy all go through it.
    public static final Set<DeviceStatus> GONE_STATUSES = DeviceStatus.FROZEN;

    public List<String> selectAssignableMachineIds(Collection<DeviceOsState> deviceOsStates) {
        return deviceOsStates.stream()
                .filter(deviceOsState -> isAssignableOrMovable(true, deviceOsState))
                .filter(OsUpdatePolicyDeviceChecker::hasNoPolicy)
                .map(DeviceOsState::getMachineId)
                .toList();
    }

    // The assignable devices and those of other policies. osUpdatePolicyId: the policy they are chosen for, its own
    // devices are left out; null = a new policy.
    public List<String> selectAssignableOrMovableMachineIds(Collection<DeviceOsState> deviceOsStates,
                                                            String osUpdatePolicyId) {
        return deviceOsStates.stream()
                .filter(deviceOsState -> isAssignableOrMovable(true, deviceOsState))
                .filter(deviceOsState -> isNotOfPolicy(deviceOsState, osUpdatePolicyId))
                .map(DeviceOsState::getMachineId)
                .toList();
    }

    private static boolean isNotOfPolicy(DeviceOsState deviceOsState, String osUpdatePolicyId) {
        return hasNoPolicy(deviceOsState)
                || !deviceOsState.getOsUpdatePolicyId().equals(osUpdatePolicyId);
    }

    private static boolean hasNoPolicy(DeviceOsState deviceOsState) {
        return deviceOsState.getOsUpdatePolicyId() == null;
    }

    public List<String> selectAssignableMachineIdsAmong(Collection<String> machineIds,
                                                        Collection<Machine> machines,
                                                        Collection<DeviceOsState> deviceOsStates) {
        List<DeviceOsState> deviceOsStatesOfNoPolicy = deviceOsStates.stream()
                .filter(OsUpdatePolicyDeviceChecker::hasNoPolicy)
                .toList();
        return selectAssignableOrMovableMachineIdsAmong(machineIds, machines, deviceOsStatesOfNoPolicy);
    }

    // The assignable devices and those of other policies.
    public List<String> selectAssignableOrMovableMachineIdsAmong(Collection<String> machineIds,
                                                                 Collection<Machine> machines,
                                                                 Collection<DeviceOsState> deviceOsStates) {
        Set<String> existingMachineIds = machines.stream()
                .filter(machine -> !GONE_STATUSES.contains(machine.getStatus()))
                .map(Machine::getMachineId)
                .collect(Collectors.toSet());
        Map<String, DeviceOsState> deviceOsStateByMachineId = deviceOsStates.stream()
                .collect(Collectors.toMap(DeviceOsState::getMachineId, Function.identity()));
        List<String> assignableMachineIds = new ArrayList<>();
        for (String machineId : machineIds) {
            boolean deviceExists = existingMachineIds.contains(machineId);
            DeviceOsState deviceOsState = deviceOsStateByMachineId.get(machineId);
            if (isAssignableOrMovable(deviceExists, deviceOsState)) {
                assignableMachineIds.add(machineId);
            }
        }
        return assignableMachineIds;
    }

    // WARNING: the one rule of which device a policy can take; the assignable devices query and the save of a
    // policy both go through it, so a change of the rule goes here and nowhere else. The query passes
    // deviceExists = true: OsUpdatePolicyService drops the OS states of gone machines before.
    // An assignable device has no policy besides, a movable one has another.
    private boolean isAssignableOrMovable(boolean deviceExists, DeviceOsState deviceOsState) {
        return deviceExists
                && deviceOsState != null
                && deviceOsState.getPlatform() == OsPlatform.WINDOWS
                && isManageable(deviceOsState)
                && deviceOsState.isOsUpdateInstallable();
    }

    private boolean isManageable(DeviceOsState deviceOsState) {
        OsUpdateManageability osUpdateManageability = deviceOsState.getManageability();
        return osUpdateManageability != null
                && osUpdateManageability.getState() == OsUpdateManageabilityState.MANAGEABLE;
    }
}
