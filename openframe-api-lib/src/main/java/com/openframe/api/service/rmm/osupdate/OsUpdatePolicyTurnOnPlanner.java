package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyChooser;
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
    private final OsUpdatePolicyChooser osUpdatePolicyChooser;
    private final OsUpdateDefaultPolicyFactory osUpdateDefaultPolicyFactory;

    // askedDeviceOsStates: the Windows devices to place. Each device no policy names joins the policy
    // OsUpdatePolicyChooser chooses; a device no policy fits joins a new policy made with the defaults of its
    // product type and the tenant's incident defaults (null = no incident).
    public OsUpdatePolicyTurnOnPlan plan(List<DeviceOsState> askedDeviceOsStates,
                                         List<OsUpdatePolicy> osUpdatePolicies,
                                         OsUpdateIncidentSettings incidentDefaults) {
        List<String> assignableMachineIdList =
                osUpdatePolicyDeviceChecker.selectAssignableMachineIds(askedDeviceOsStates);
        Set<String> assignableMachineIds = new HashSet<>(assignableMachineIdList);
        List<DeviceOsState> withoutPolicyDeviceOsStates = askedDeviceOsStates.stream()
                .filter(deviceOsState -> deviceOsState.getOsUpdatePolicyId() == null)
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
            OsUpdatePolicy osUpdatePolicy = osUpdatePolicyChooser.choose(assignableDeviceOsState, osUpdatePolicies);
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
        targets.addAll(toDefaultPolicyTargets(addedMachineIdsByProductType, incidentDefaults));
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
            Map<OsProductType, List<String>> addedMachineIdsByProductType, OsUpdateIncidentSettings incidentDefaults) {
        return addedMachineIdsByProductType.entrySet().stream()
                .map(addedMachineIds -> toDefaultPolicyTarget(addedMachineIds, incidentDefaults))
                .toList();
    }

    private OsUpdatePolicyTurnOnTarget toDefaultPolicyTarget(Map.Entry<OsProductType, List<String>> addedMachineIds,
                                                             OsUpdateIncidentSettings incidentDefaults) {
        List<String> machineIds = addedMachineIds.getValue();
        OsProductType osProductType = addedMachineIds.getKey();
        OsUpdatePolicy defaultOsUpdatePolicy = osUpdateDefaultPolicyFactory.create(osProductType, incidentDefaults);
        return toTarget(defaultOsUpdatePolicy, machineIds);
    }

    private OsUpdatePolicyTurnOnTarget toTarget(OsUpdatePolicy osUpdatePolicy, List<String> addedMachineIds) {
        return OsUpdatePolicyTurnOnTarget.builder()
                .osUpdatePolicy(osUpdatePolicy)
                .addedMachineIds(addedMachineIds)
                .build();
    }
}
