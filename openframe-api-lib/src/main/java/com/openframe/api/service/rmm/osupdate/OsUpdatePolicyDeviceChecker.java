package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdatePolicyDeviceChecker {

    public List<String> selectAssignableMachineIds(Collection<DeviceOsState> deviceOsStates,
                                                   Collection<OsUpdatePolicy> osUpdatePolicies) {
        Set<String> machineIdsOfPolicies = machineIdsOf(osUpdatePolicies);
        return deviceOsStates.stream()
                .filter(deviceOsState -> isAssignable(true, deviceOsState, machineIdsOfPolicies))
                .map(DeviceOsState::getMachineId)
                .toList();
    }

    public List<String> selectAssignableMachineIdsAmong(Collection<String> machineIds,
                                                        Collection<Machine> machines,
                                                        Collection<DeviceOsState> deviceOsStates,
                                                        Collection<OsUpdatePolicy> otherOsUpdatePolicies) {
        Set<String> existingMachineIds = machines.stream()
                .filter(machine -> machine.getStatus() != DeviceStatus.DELETED)
                .map(Machine::getMachineId)
                .collect(Collectors.toSet());
        Map<String, DeviceOsState> deviceOsStateByMachineId = deviceOsStates.stream()
                .collect(Collectors.toMap(DeviceOsState::getMachineId, Function.identity()));
        Set<String> machineIdsOfOtherPolicies = machineIdsOf(otherOsUpdatePolicies);
        List<String> assignableMachineIds = new ArrayList<>();
        for (String machineId : machineIds) {
            boolean deviceExists = existingMachineIds.contains(machineId);
            DeviceOsState deviceOsState = deviceOsStateByMachineId.get(machineId);
            if (isAssignable(deviceExists, deviceOsState, machineIdsOfOtherPolicies)) {
                assignableMachineIds.add(machineId);
            }
        }
        return assignableMachineIds;
    }

    // WARNING: the one rule of which device a policy can take; the assignable devices query and the save of a
    // policy both go through it, so a change of the rule goes here and nowhere else. The query passes
    // deviceExists = true: the device listing drops deleted machines itself.
    private boolean isAssignable(boolean deviceExists, DeviceOsState deviceOsState,
                                 Set<String> machineIdsOfOtherPolicies) {
        return deviceExists
                && deviceOsState != null
                && deviceOsState.getPlatform() == OsPlatform.WINDOWS
                && isManageable(deviceOsState)
                && !machineIdsOfOtherPolicies.contains(deviceOsState.getMachineId());
    }

    private boolean isManageable(DeviceOsState deviceOsState) {
        OsUpdateManageability osUpdateManageability = deviceOsState.getManageability();
        return osUpdateManageability != null
                && osUpdateManageability.getState() == OsUpdateManageabilityState.MANAGEABLE;
    }

    // A policy stored before the device list moved to the top level has no list.
    private Set<String> machineIdsOf(Collection<OsUpdatePolicy> osUpdatePolicies) {
        return osUpdatePolicies.stream()
                .map(OsUpdatePolicy::getMachineIds)
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .collect(Collectors.toSet());
    }
}
