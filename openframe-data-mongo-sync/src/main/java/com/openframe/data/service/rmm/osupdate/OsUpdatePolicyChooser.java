package com.openframe.data.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.model.rmm.osupdate.OsUpdatePolicyDeviceGroup;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class OsUpdatePolicyChooser {

    // The policy a device without one joins: the policy that names the most devices of its organization and
    // product type; no policy names such a device = the policy that names the most devices of its product type.
    // Equal numbers = the policy created first. A disabled policy is chosen as an enabled one.
    // Null = the product type of the device is not reported, or no policy names a device of that type.
    public OsUpdatePolicy choose(DeviceOsState deviceOsState,
                                 Collection<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups) {
        OsProductType osProductType = deviceOsState.getOsProductType();
        if (osProductType == null) {
            return null;
        }
        String organizationId = deviceOsState.getOrganizationId();
        List<OsUpdatePolicyDeviceGroup> groupsOfProductType = osUpdatePolicyDeviceGroups.stream()
                .filter(osUpdatePolicyDeviceGroup -> osUpdatePolicyDeviceGroup.getOsProductType() == osProductType)
                .toList();
        List<OsUpdatePolicyDeviceGroup> groupsOfOrganization = groupsOfProductType.stream()
                .filter(osUpdatePolicyDeviceGroup ->
                        Objects.equals(osUpdatePolicyDeviceGroup.getOrganizationId(), organizationId))
                .toList();
        OsUpdatePolicy osUpdatePolicyOfOrganization = findWithMostDevices(groupsOfOrganization);
        if (osUpdatePolicyOfOrganization != null) {
            return osUpdatePolicyOfOrganization;
        }
        return findWithMostDevices(groupsOfProductType);
    }

    private OsUpdatePolicy findWithMostDevices(List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups) {
        Map<String, Long> deviceCountByPolicyId = new HashMap<>();
        Map<String, OsUpdatePolicy> osUpdatePolicyById = new HashMap<>();
        for (OsUpdatePolicyDeviceGroup osUpdatePolicyDeviceGroup : osUpdatePolicyDeviceGroups) {
            OsUpdatePolicy osUpdatePolicy = osUpdatePolicyDeviceGroup.getOsUpdatePolicy();
            String policyId = osUpdatePolicy.getId();
            deviceCountByPolicyId.merge(policyId, osUpdatePolicyDeviceGroup.getDeviceCount(), Long::sum);
            osUpdatePolicyById.put(policyId, osUpdatePolicy);
        }
        Comparator<OsUpdatePolicy> mostDevicesFirst = Comparator
                .comparing((OsUpdatePolicy osUpdatePolicy) -> deviceCountByPolicyId.get(osUpdatePolicy.getId()),
                        Comparator.reverseOrder())
                .thenComparing(OsUpdatePolicy::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(OsUpdatePolicy::getId);
        return osUpdatePolicyById.values().stream()
                .min(mostDevicesFirst)
                .orElse(null);
    }
}
