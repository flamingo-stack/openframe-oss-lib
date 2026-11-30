package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCheckResult;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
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
                .filter(deviceOsState -> isAssignable(deviceOsState, machineIdsOfPolicies))
                .map(DeviceOsState::getMachineId)
                .toList();
    }

    // machines and deviceOsStates = what the tenant stores for machineIds: an id with no machine is UNKNOWN.
    public Map<String, OsUpdatePolicyDeviceCheckResult> checkDevices(Collection<String> machineIds,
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
        Map<String, OsUpdatePolicyDeviceCheckResult> resultByMachineId = new LinkedHashMap<>();
        for (String machineId : machineIds) {
            boolean deviceExists = existingMachineIds.contains(machineId);
            DeviceOsState deviceOsState = deviceOsStateByMachineId.get(machineId);
            OsUpdatePolicyDeviceCheckResult osUpdatePolicyDeviceCheckResult =
                    check(machineId, deviceExists, deviceOsState, machineIdsOfOtherPolicies);
            resultByMachineId.put(machineId, osUpdatePolicyDeviceCheckResult);
        }
        return resultByMachineId;
    }

    // WARNING: the one rule of which device a policy can take; the assignable devices query and the save of a
    // policy both go through it, so a change of the rule goes here and nowhere else.
    private OsUpdatePolicyDeviceCheckResult check(String machineId, boolean deviceExists, DeviceOsState deviceOsState,
                                                  Set<String> machineIdsOfOtherPolicies) {
        if (!deviceExists) {
            return OsUpdatePolicyDeviceCheckResult.UNKNOWN;
        }
        if (deviceOsState == null) {
            return OsUpdatePolicyDeviceCheckResult.NO_OS_REPORT;
        }
        if (deviceOsState.getPlatform() != OsPlatform.WINDOWS) {
            return OsUpdatePolicyDeviceCheckResult.NOT_WINDOWS;
        }
        if (!isManageable(deviceOsState)) {
            return OsUpdatePolicyDeviceCheckResult.NOT_MANAGEABLE;
        }
        if (machineIdsOfOtherPolicies.contains(machineId)) {
            return OsUpdatePolicyDeviceCheckResult.IN_ANOTHER_POLICY;
        }
        return OsUpdatePolicyDeviceCheckResult.ASSIGNABLE;
    }

    // The device listing drops deleted machines itself, so a reported state counts as an existing device here.
    private boolean isAssignable(DeviceOsState deviceOsState, Set<String> machineIdsOfPolicies) {
        String machineId = deviceOsState.getMachineId();
        OsUpdatePolicyDeviceCheckResult osUpdatePolicyDeviceCheckResult =
                check(machineId, true, deviceOsState, machineIdsOfPolicies);
        return osUpdatePolicyDeviceCheckResult == OsUpdatePolicyDeviceCheckResult.ASSIGNABLE;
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
