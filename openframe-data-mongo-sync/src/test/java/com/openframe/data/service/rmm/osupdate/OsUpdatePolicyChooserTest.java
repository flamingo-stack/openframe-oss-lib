package com.openframe.data.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.model.rmm.osupdate.OsUpdatePolicyDeviceGroup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyChooserTest {

    private static final String MACHINE_ID = "machine-new";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String OTHER_ORGANIZATION_ID = "org-2";
    private static final String ORGANIZATION_WITHOUT_POLICIES = "org-3";
    private static final String NO_ORGANIZATION = null;
    private static final Instant CREATED_FIRST = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant CREATED_SECOND = Instant.parse("2026-10-02T00:00:00Z");
    private static final Instant NO_CREATION_TIME = null;

    private final OsUpdatePolicyChooser osUpdatePolicyChooser = new OsUpdatePolicyChooser();

    private OsUpdatePolicy firstPolicy;
    private OsUpdatePolicy secondPolicy;
    private DeviceOsState workstation;

    @BeforeEach
    void setUp() {
        firstPolicy = policy("policy-a", CREATED_FIRST);
        secondPolicy = policy("policy-b", CREATED_SECOND);
        workstation = deviceOsState(ORGANIZATION_ID, OsProductType.WORKSTATION);
    }

    @Test
    void choose_policiesNamingDevicesOfItsOrganizationAndProductType_theOneWithTheMostOfThem() {
        // setup
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups = List.of(
                group(firstPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2),
                group(secondPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 3),
                group(firstPolicy, OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION, 10),
                group(firstPolicy, ORGANIZATION_ID, OsProductType.SERVER, 9));

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicyDeviceGroups);

        // verifications
        assertThat(chosen).isSameAs(secondPolicy);
    }

    @Test
    void choose_noPolicyNamesADeviceOfItsOrganization_theOneWithTheMostDevicesOfItsProductTypeInEveryOrganization() {
        // setup
        DeviceOsState workstationOfAnOrganizationWithoutPolicies =
                deviceOsState(ORGANIZATION_WITHOUT_POLICIES, OsProductType.WORKSTATION);
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups = List.of(
                group(firstPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 3),
                group(secondPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2),
                group(secondPolicy, OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION, 2),
                group(firstPolicy, ORGANIZATION_WITHOUT_POLICIES, OsProductType.SERVER, 50));

        // execution
        OsUpdatePolicy chosen =
                osUpdatePolicyChooser.choose(workstationOfAnOrganizationWithoutPolicies, osUpdatePolicyDeviceGroups);

        // verifications
        assertThat(chosen).isSameAs(secondPolicy);
    }

    @Test
    void choose_deviceInNoOrganization_thePolicyWithTheMostDevicesInNoOrganization() {
        // setup
        DeviceOsState workstationInNoOrganization = deviceOsState(NO_ORGANIZATION, OsProductType.WORKSTATION);
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups = List.of(
                group(firstPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 5),
                group(secondPolicy, NO_ORGANIZATION, OsProductType.WORKSTATION, 1));

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstationInNoOrganization, osUpdatePolicyDeviceGroups);

        // verifications
        assertThat(chosen).isSameAs(secondPolicy);
    }

    @Test
    void choose_equalNumbers_thePolicyCreatedFirst() {
        // setup
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups = List.of(
                group(secondPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2),
                group(firstPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2));

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicyDeviceGroups);

        // verifications
        assertThat(chosen).isSameAs(firstPolicy);
    }

    @Test
    void choose_equalNumbersAndAPolicyWithoutACreationTime_thePolicyWithACreationTime() {
        // setup
        OsUpdatePolicy policyWithoutACreationTime = policy("policy-0", NO_CREATION_TIME);
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups = List.of(
                group(policyWithoutACreationTime, ORGANIZATION_ID, OsProductType.WORKSTATION, 2),
                group(secondPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2));

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicyDeviceGroups);

        // verifications
        assertThat(chosen).isSameAs(secondPolicy);
    }

    @Test
    void choose_equalNumbersAndCreationTimes_thePolicyWithTheSmallerId() {
        // setup
        OsUpdatePolicy policyCreatedAtTheSameTime = policy("policy-0", CREATED_FIRST);
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups = List.of(
                group(firstPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2),
                group(policyCreatedAtTheSameTime, ORGANIZATION_ID, OsProductType.WORKSTATION, 2));

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicyDeviceGroups);

        // verifications
        assertThat(chosen).isSameAs(policyCreatedAtTheSameTime);
    }

    @Test
    void choose_disabledPolicyWithTheMostDevices_chosenLikeAnEnabledOne() {
        // setup
        firstPolicy.setEnabled(true);
        secondPolicy.setEnabled(false);
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups = List.of(
                group(firstPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 1),
                group(secondPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2));

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicyDeviceGroups);

        // verifications
        assertThat(chosen).isSameAs(secondPolicy);
    }

    @Test
    void choose_productTypeNotReported_noPolicy() {
        // setup
        DeviceOsState deviceOfAnOldAgent = deviceOsState(ORGANIZATION_ID, null);
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups =
                List.of(group(firstPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2));

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(deviceOfAnOldAgent, osUpdatePolicyDeviceGroups);

        // verifications
        assertThat(chosen).isNull();
    }

    @Test
    void choose_noPolicyNamesADeviceOfItsProductType_noPolicy() {
        // setup
        DeviceOsState server = deviceOsState(ORGANIZATION_ID, OsProductType.SERVER);
        List<OsUpdatePolicyDeviceGroup> osUpdatePolicyDeviceGroups =
                List.of(group(firstPolicy, ORGANIZATION_ID, OsProductType.WORKSTATION, 2));

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(server, osUpdatePolicyDeviceGroups);

        // verifications
        assertThat(chosen).isNull();
    }

    private static OsUpdatePolicy policy(String id, Instant createdAt) {
        return OsUpdatePolicy.builder().id(id).createdAt(createdAt).build();
    }

    private static DeviceOsState deviceOsState(String organizationId, OsProductType osProductType) {
        return DeviceOsState.builder()
                .machineId(MACHINE_ID)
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
