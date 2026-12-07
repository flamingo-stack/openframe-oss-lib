package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.model.rmm.osupdate.OsUpdatePolicyDeviceGroup;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyChooser;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyDeviceGrouper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyTurnOnPlanner {

    private final OsUpdatePolicyDeviceChecker osUpdatePolicyDeviceChecker;
    private final OsUpdatePolicyDeviceGrouper osUpdatePolicyDeviceGrouper;
    private final OsUpdatePolicyChooser osUpdatePolicyChooser;
    private final OsUpdateDefaultPolicyFactory osUpdateDefaultPolicyFactory;

    // askedDeviceOsStates: the Windows devices to place, a part of tenantDeviceOsStates. Each device no policy
    // names joins the policy OsUpdatePolicyChooser chooses; a device no policy fits joins a new policy made with
    // the defaults of its product type. WARNING: the policies are chosen by the devices they name now, not by the
    // devices this plan adds.
    public OsUpdatePolicyTurnOnPlan plan(List<DeviceOsState> askedDeviceOsStates,
                                         List<DeviceOsState> tenantDeviceOsStates,
                                         List<OsUpdatePolicy> osUpdatePolicies) {
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups =
                osUpdatePolicyDeviceGrouper.group(osUpdatePolicies, tenantDeviceOsStates);
        List<String> assignableMachineIdList =
                osUpdatePolicyDeviceChecker.selectAssignableMachineIds(askedDeviceOsStates, osUpdatePolicies);
        Set<String> assignableMachineIds = new HashSet<>(assignableMachineIdList);
        Set<String> machineIdsOfPolicies = toMachineIds(osUpdatePolicies);
        List<DeviceOsState> withoutPolicyDeviceOsStates = askedDeviceOsStates.stream()
                .filter(deviceOsState -> !machineIdsOfPolicies.contains(deviceOsState.getMachineId()))
                .toList();
        List<DeviceOsState> notManageableDeviceOsStates = withoutPolicyDeviceOsStates.stream()
                .filter(deviceOsState -> !assignableMachineIds.contains(deviceOsState.getMachineId()))
                .toList();
        List<DeviceOsState> assignableDeviceOsStates = withoutPolicyDeviceOsStates.stream()
                .filter(deviceOsState -> assignableMachineIds.contains(deviceOsState.getMachineId()))
                .toList();
        List<DeviceOsState> productTypeNotReportedDeviceOsStates = assignableDeviceOsStates.stream()
                .filter(deviceOsState -> deviceOsState.getOsProductType() == null)
                .toList();
        Map<String, List<String>> addedMachineIdsByPolicyId = new HashMap<>();
        Map<OsProductType, List<String>> addedMachineIdsByProductType = new EnumMap<>(OsProductType.class);
        for (DeviceOsState assignableDeviceOsState : assignableDeviceOsStates) {
            String machineId = assignableDeviceOsState.getMachineId();
            OsProductType osProductType = assignableDeviceOsState.getOsProductType();
            OsUpdatePolicy osUpdatePolicy =
                    osUpdatePolicyChooser.choose(assignableDeviceOsState, osUpdatePolicyDeviceGroups);
            if (osUpdatePolicy != null) {
                addedMachineIdsByPolicyId.computeIfAbsent(osUpdatePolicy.getId(), absent -> new ArrayList<>())
                        .add(machineId);
            } else if (osProductType != null) {
                addedMachineIdsByProductType.computeIfAbsent(osProductType, absent -> new ArrayList<>())
                        .add(machineId);
            }
        }
        List<OsUpdatePolicyTurnOnTarget> targets = new ArrayList<>();
        targets.addAll(toStoredPolicyTargets(osUpdatePolicies, addedMachineIdsByPolicyId));
        targets.addAll(toDefaultPolicyTargets(addedMachineIdsByProductType));
        return OsUpdatePolicyTurnOnPlan.builder()
                .targets(targets)
                .notManageableDeviceOsStates(notManageableDeviceOsStates)
                .productTypeNotReportedDeviceOsStates(productTypeNotReportedDeviceOsStates)
                .build();
    }

    private List<OsUpdatePolicyTurnOnTarget> toStoredPolicyTargets(
            List<OsUpdatePolicy> osUpdatePolicies, Map<String, List<String>> addedMachineIdsByPolicyId) {
        return osUpdatePolicies.stream()
                .filter(osUpdatePolicy -> addedMachineIdsByPolicyId.containsKey(osUpdatePolicy.getId()))
                .map(osUpdatePolicy -> toTarget(osUpdatePolicy, addedMachineIdsByPolicyId.get(osUpdatePolicy.getId())))
                .toList();
    }

    // EnumMap: the workstations before the servers.
    private List<OsUpdatePolicyTurnOnTarget> toDefaultPolicyTargets(
            Map<OsProductType, List<String>> addedMachineIdsByProductType) {
        return addedMachineIdsByProductType.entrySet().stream()
                .map(this::toDefaultPolicyTarget)
                .toList();
    }

    private OsUpdatePolicyTurnOnTarget toDefaultPolicyTarget(Map.Entry<OsProductType, List<String>> addedMachineIds) {
        List<String> machineIds = addedMachineIds.getValue();
        OsProductType osProductType = addedMachineIds.getKey();
        OsUpdatePolicy defaultOsUpdatePolicy = osUpdateDefaultPolicyFactory.create(osProductType, machineIds);
        return toTarget(defaultOsUpdatePolicy, machineIds);
    }

    private OsUpdatePolicyTurnOnTarget toTarget(OsUpdatePolicy osUpdatePolicy, List<String> addedMachineIds) {
        return OsUpdatePolicyTurnOnTarget.builder()
                .osUpdatePolicy(osUpdatePolicy)
                .addedMachineIds(addedMachineIds)
                .build();
    }

    // A policy stored before the device list moved to the top level has no list.
    private Set<String> toMachineIds(List<OsUpdatePolicy> osUpdatePolicies) {
        Set<String> machineIds = new HashSet<>();
        for (OsUpdatePolicy osUpdatePolicy : osUpdatePolicies) {
            if (osUpdatePolicy.getMachineIds() != null) {
                machineIds.addAll(osUpdatePolicy.getMachineIds());
            }
        }
        return machineIds;
    }
}
