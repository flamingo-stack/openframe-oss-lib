package com.openframe.data.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.model.rmm.osupdate.OsUpdatePolicyDeviceGroup;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class OsUpdatePolicyDeviceGrouper {

    // A device that did not report its OS, or whose product type is not reported, is in no group.
    public List<OsUpdatePolicyDeviceGroup> group(Collection<OsUpdatePolicy> osUpdatePolicies,
                                                 Collection<DeviceOsState> deviceOsStates) {
        Map<String, DeviceOsState> deviceOsStateByMachineId = new HashMap<>();
        deviceOsStates.forEach(deviceOsState ->
                deviceOsStateByMachineId.put(deviceOsState.getMachineId(), deviceOsState));
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups = new ArrayList<>();
        for (OsUpdatePolicy osUpdatePolicy : osUpdatePolicies) {
            for (OsProductType osProductType : OsProductType.values()) {
                List<OsUpdatePolicyDeviceGroup> groupsOfProductType =
                        groupByOrganization(osUpdatePolicy, osProductType, deviceOsStateByMachineId);
                osUpdatePolicyDeviceGroups.addAll(groupsOfProductType);
            }
        }
        return osUpdatePolicyDeviceGroups;
    }

    private List<OsUpdatePolicyDeviceGroup> groupByOrganization(OsUpdatePolicy osUpdatePolicy,
                                                                OsProductType osProductType,
                                                                Map<String, DeviceOsState> deviceOsStateByMachineId) {
        // A policy stored before the device list moved to the top level has no list.
        List<String> machineIds = osUpdatePolicy.getMachineIds() == null ? List.of() : osUpdatePolicy.getMachineIds();
        Map<String, Long> deviceCountByOrganizationId = new HashMap<>();
        for (String machineId : machineIds) {
            DeviceOsState deviceOsState = deviceOsStateByMachineId.get(machineId);
            boolean reported = deviceOsState != null;
            boolean ofProductType = reported && deviceOsState.getOsProductType() == osProductType;
            if (ofProductType) {
                deviceCountByOrganizationId.merge(deviceOsState.getOrganizationId(), 1L, Long::sum);
            }
        }
        return deviceCountByOrganizationId.entrySet().stream()
                .map(deviceCountOfOrganization -> toGroup(osUpdatePolicy, osProductType, deviceCountOfOrganization))
                .toList();
    }

    private OsUpdatePolicyDeviceGroup toGroup(OsUpdatePolicy osUpdatePolicy, OsProductType osProductType,
                                              Map.Entry<String, Long> deviceCountOfOrganization) {
        return OsUpdatePolicyDeviceGroup.builder()
                .osUpdatePolicy(osUpdatePolicy)
                .organizationId(deviceCountOfOrganization.getKey())
                .osProductType(osProductType)
                .deviceCount(deviceCountOfOrganization.getValue())
                .build();
    }
}
