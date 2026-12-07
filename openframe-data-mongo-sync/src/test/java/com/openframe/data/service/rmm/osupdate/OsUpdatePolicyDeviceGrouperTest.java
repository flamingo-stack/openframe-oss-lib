package com.openframe.data.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.model.rmm.osupdate.OsUpdatePolicyDeviceGroup;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyDeviceGrouperTest {

    private static final String ORGANIZATION_ID = "org-1";
    private static final String OTHER_ORGANIZATION_ID = "org-2";
    private static final String NO_ORGANIZATION = null;
    private static final OsProductType NOT_REPORTED = null;

    private final OsUpdatePolicyDeviceGrouper osUpdatePolicyDeviceGrouper = new OsUpdatePolicyDeviceGrouper();

    @Test
    void group_policyNamingDevicesOfTwoOrganizationsAndBothProductTypes_oneGroupPerOrganizationAndProductType() {
        // setup
        OsUpdatePolicy osUpdatePolicy =
                policy("policy-1", List.of("machine-1", "machine-2", "machine-3", "machine-4"));
        List<OsUpdatePolicy> osUpdatePolicies = List.of(osUpdatePolicy);
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsState("machine-1", ORGANIZATION_ID, OsProductType.WORKSTATION),
                deviceOsState("machine-2", ORGANIZATION_ID, OsProductType.WORKSTATION),
                deviceOsState("machine-3", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION),
                deviceOsState("machine-4", ORGANIZATION_ID, OsProductType.SERVER));
        OsUpdatePolicyDeviceGroup workstationsOfTheOrganization =
                group(osUpdatePolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2);
        OsUpdatePolicyDeviceGroup workstationsOfTheOtherOrganization =
                group(osUpdatePolicy, OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION, 1);
        OsUpdatePolicyDeviceGroup serversOfTheOrganization =
                group(osUpdatePolicy, ORGANIZATION_ID, OsProductType.SERVER, 1);

        // execution
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups =
                osUpdatePolicyDeviceGrouper.group(osUpdatePolicies, deviceOsStates);

        // verifications
        assertThat(osUpdatePolicyDeviceGroups).containsExactlyInAnyOrder(
                workstationsOfTheOrganization, workstationsOfTheOtherOrganization, serversOfTheOrganization);
    }

    @Test
    void group_twoPolicies_eachCountsOnlyTheDevicesItNames() {
        // setup
        OsUpdatePolicy laptopsPolicy = policy("policy-laptops", List.of("machine-1"));
        OsUpdatePolicy kiosksPolicy = policy("policy-kiosks", List.of("machine-2", "machine-3"));
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, kiosksPolicy);
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsState("machine-1", ORGANIZATION_ID, OsProductType.WORKSTATION),
                deviceOsState("machine-2", ORGANIZATION_ID, OsProductType.WORKSTATION),
                deviceOsState("machine-3", ORGANIZATION_ID, OsProductType.WORKSTATION),
                deviceOsState("machine-without-a-policy", ORGANIZATION_ID, OsProductType.WORKSTATION));
        OsUpdatePolicyDeviceGroup laptops = group(laptopsPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 1);
        OsUpdatePolicyDeviceGroup kiosks = group(kiosksPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2);

        // execution
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups =
                osUpdatePolicyDeviceGrouper.group(osUpdatePolicies, deviceOsStates);

        // verifications
        assertThat(osUpdatePolicyDeviceGroups).containsExactlyInAnyOrder(laptops, kiosks);
    }

    @Test
    void group_devicesWithoutAStateOrAProductType_inNoGroup() {
        // setup
        OsUpdatePolicy osUpdatePolicy =
                policy("policy-1", List.of("machine-without-a-state", "machine-of-an-old-agent", "machine-3"));
        List<OsUpdatePolicy> osUpdatePolicies = List.of(osUpdatePolicy);
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsState("machine-of-an-old-agent", ORGANIZATION_ID, NOT_REPORTED),
                deviceOsState("machine-3", ORGANIZATION_ID, OsProductType.SERVER));
        OsUpdatePolicyDeviceGroup serversOfTheOrganization =
                group(osUpdatePolicy, ORGANIZATION_ID, OsProductType.SERVER, 1);

        // execution
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups =
                osUpdatePolicyDeviceGrouper.group(osUpdatePolicies, deviceOsStates);

        // verifications
        assertThat(osUpdatePolicyDeviceGroups).containsExactly(serversOfTheOrganization);
    }

    @Test
    void group_devicesInNoOrganization_theirOwnGroup() {
        // setup
        OsUpdatePolicy osUpdatePolicy = policy("policy-1", List.of("machine-1", "machine-2", "machine-3"));
        List<OsUpdatePolicy> osUpdatePolicies = List.of(osUpdatePolicy);
        List<DeviceOsState> deviceOsStates = List.of(
                deviceOsState("machine-1", NO_ORGANIZATION, OsProductType.WORKSTATION),
                deviceOsState("machine-2", NO_ORGANIZATION, OsProductType.WORKSTATION),
                deviceOsState("machine-3", ORGANIZATION_ID, OsProductType.WORKSTATION));
        OsUpdatePolicyDeviceGroup workstationsInNoOrganization =
                group(osUpdatePolicy, NO_ORGANIZATION, OsProductType.WORKSTATION, 2);
        OsUpdatePolicyDeviceGroup workstationsOfTheOrganization =
                group(osUpdatePolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 1);

        // execution
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups =
                osUpdatePolicyDeviceGrouper.group(osUpdatePolicies, deviceOsStates);

        // verifications
        assertThat(osUpdatePolicyDeviceGroups)
                .containsExactlyInAnyOrder(workstationsInNoOrganization, workstationsOfTheOrganization);
    }

    @Test
    void group_policyOfTheOldShapeWithoutADeviceList_noGroup() {
        // setup
        OsUpdatePolicy oldShapePolicy = policy("policy-1", null);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(oldShapePolicy);
        List<DeviceOsState> deviceOsStates =
                List.of(deviceOsState("machine-1", ORGANIZATION_ID, OsProductType.WORKSTATION));

        // execution
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups =
                osUpdatePolicyDeviceGrouper.group(osUpdatePolicies, deviceOsStates);

        // verifications
        assertThat(osUpdatePolicyDeviceGroups).isEmpty();
    }

    private static OsUpdatePolicy policy(String id, List<String> machineIds) {
        return OsUpdatePolicy.builder().id(id).machineIds(machineIds).build();
    }

    private static DeviceOsState deviceOsState(String machineId, String organizationId,
                                               OsProductType osProductType) {
        return DeviceOsState.builder()
                .machineId(machineId)
                .organizationId(organizationId)
                .osProductType(osProductType)
                .build();
    }

    private static OsUpdatePolicyDeviceGroup group(OsUpdatePolicy osUpdatePolicy, String organizationId,
                                                   OsProductType osProductType, long deviceCount) {
        return OsUpdatePolicyDeviceGroup.builder()
                .osUpdatePolicy(osUpdatePolicy)
                .organizationId(organizationId)
                .osProductType(osProductType)
                .deviceCount(deviceCount)
                .build();
    }
}
