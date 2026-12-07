package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyChooser;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyDeviceGrouper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyTurnOnPlannerTest {

    private static final String ORGANIZATION_ID = "org-1";
    private static final String OTHER_ORGANIZATION_ID = "org-2";
    private static final String ORGANIZATION_WITHOUT_POLICIES = "org-3";
    private static final Instant CREATED_FIRST = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant CREATED_SECOND = Instant.parse("2026-10-02T00:00:00Z");
    private static final OsProductType NOT_REPORTED = null;
    private static final List<OsUpdatePolicy> NO_POLICY = List.of();

    private final OsUpdateDefaultPolicyFactory osUpdateDefaultPolicyFactory = new OsUpdateDefaultPolicyFactory();
    private final OsUpdatePolicyTurnOnPlanner osUpdatePolicyTurnOnPlanner = new OsUpdatePolicyTurnOnPlanner(
            new OsUpdatePolicyDeviceChecker(), new OsUpdatePolicyDeviceGrouper(), new OsUpdatePolicyChooser(),
            osUpdateDefaultPolicyFactory);

    private DeviceOsState laptop;
    private DeviceOsState server;
    private OsUpdatePolicy laptopsPolicy;
    private OsUpdatePolicy serversPolicy;

    @BeforeEach
    void setUp() {
        laptop = manageable("machine-laptop", ORGANIZATION_ID, OsProductType.WORKSTATION);
        server = manageable("machine-server", ORGANIZATION_ID, OsProductType.SERVER);
        laptopsPolicy = policy("policy-laptops", CREATED_FIRST, List.of("machine-laptop"));
        serversPolicy = policy("policy-servers", CREATED_SECOND, List.of("machine-server"));
    }

    @Test
    void plan_devicesWithoutAPolicyAndPoliciesNamingDevicesOfTheirKind_eachJoinsThePolicyOfItsKind() {
        // setup
        DeviceOsState newLaptop = manageable("machine-3", ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState newServer = manageable("machine-4", ORGANIZATION_ID, OsProductType.SERVER);
        DeviceOsState newLaptopOfAnotherOrganization =
                manageable("machine-5", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        List<DeviceOsState> deviceOsStates =
                List.of(laptop, server, newLaptop, newServer, newLaptopOfAnotherOrganization);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, serversPolicy);
        OsUpdatePolicyTurnOnPlan expected = OsUpdatePolicyTurnOnPlan.builder()
                .targets(List.of(
                        target(laptopsPolicy, List.of("machine-3", "machine-5")),
                        target(serversPolicy, List.of("machine-4"))))
                .notManageableDeviceOsStates(List.of())
                .productTypeNotReportedDeviceOsStates(List.of())
                .build();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, deviceOsStates, osUpdatePolicies);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan).isEqualTo(expected);
    }

    @Test
    void plan_noPolicyNamesADeviceOfTheProductType_newDefaultPoliciesTheWorkstationsBeforeTheServers() {
        // setup
        DeviceOsState newServer = manageable("machine-1", ORGANIZATION_ID, OsProductType.SERVER);
        DeviceOsState newLaptop = manageable("machine-2", ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState newLaptopOfAnotherOrganization =
                manageable("machine-3", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        List<DeviceOsState> deviceOsStates = List.of(newServer, newLaptop, newLaptopOfAnotherOrganization);
        List<String> workstationMachineIds = List.of("machine-2", "machine-3");
        List<String> serverMachineIds = List.of("machine-1");
        OsUpdatePolicy workstationsPolicy =
                osUpdateDefaultPolicyFactory.create(OsProductType.WORKSTATION, workstationMachineIds);
        OsUpdatePolicy newServersPolicy = osUpdateDefaultPolicyFactory.create(OsProductType.SERVER, serverMachineIds);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, deviceOsStates, NO_POLICY);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets()).containsExactly(
                target(workstationsPolicy, workstationMachineIds), target(newServersPolicy, serverMachineIds));
    }

    @Test
    void plan_storedAndNewTargets_storedPoliciesInTheOrderGivenThenTheNewOnes() {
        // setup
        OsUpdatePolicy kiosksPolicy = policy("policy-kiosks", CREATED_SECOND, List.of("machine-kiosk"));
        DeviceOsState kiosk = manageable("machine-kiosk", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState newServer = manageable("machine-1", ORGANIZATION_ID, OsProductType.SERVER);
        DeviceOsState newKiosk = manageable("machine-2", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState newLaptop = manageable("machine-3", ORGANIZATION_ID, OsProductType.WORKSTATION);
        List<DeviceOsState> deviceOsStates = List.of(laptop, kiosk, newServer, newKiosk, newLaptop);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, kiosksPolicy);
        List<String> serverMachineIds = List.of("machine-1");
        OsUpdatePolicy newServersPolicy = osUpdateDefaultPolicyFactory.create(OsProductType.SERVER, serverMachineIds);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, deviceOsStates, osUpdatePolicies);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets()).containsExactly(
                target(laptopsPolicy, List.of("machine-3")),
                target(kiosksPolicy, List.of("machine-2")),
                target(newServersPolicy, serverMachineIds));
    }

    @Test
    void plan_devicesAPolicyAlreadyNames_inNoneOfTheLists() {
        // setup
        DeviceOsState namedNotManageable = notManageable("machine-2", OsProductType.WORKSTATION);
        DeviceOsState namedWithoutAProductType = manageable("machine-3", ORGANIZATION_ID, NOT_REPORTED);
        OsUpdatePolicy osUpdatePolicy =
                policy("policy-1", CREATED_FIRST, List.of("machine-laptop", "machine-2", "machine-3"));
        List<DeviceOsState> deviceOsStates = List.of(laptop, namedNotManageable, namedWithoutAProductType);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(osUpdatePolicy);
        OsUpdatePolicyTurnOnPlan nothingToDo = emptyPlan();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, deviceOsStates, osUpdatePolicies);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan).isEqualTo(nothingToDo);
    }

    @Test
    void plan_devicesWeCannotManage_leftOutAsNotManageableWhateverTheirProductType() {
        // setup
        DeviceOsState notManageableLaptop = notManageable("machine-1", OsProductType.WORKSTATION);
        DeviceOsState laptopWithoutManageability = manageable("machine-2", ORGANIZATION_ID, OsProductType.WORKSTATION);
        laptopWithoutManageability.setManageability(null);
        DeviceOsState notManageableOfAnOldAgent = notManageable("machine-3", NOT_REPORTED);
        List<DeviceOsState> deviceOsStates =
                List.of(notManageableLaptop, laptopWithoutManageability, notManageableOfAnOldAgent);
        OsUpdatePolicyTurnOnPlan expected = OsUpdatePolicyTurnOnPlan.builder()
                .targets(List.of())
                .notManageableDeviceOsStates(deviceOsStates)
                .productTypeNotReportedDeviceOsStates(List.of())
                .build();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, deviceOsStates, NO_POLICY);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan).isEqualTo(expected);
    }

    @Test
    void plan_manageableDeviceThatDoesNotReportItsProductType_leftOutAsProductTypeNotReported() {
        // setup
        DeviceOsState deviceOfAnOldAgent = manageable("machine-1", ORGANIZATION_ID, NOT_REPORTED);
        List<DeviceOsState> deviceOsStates = List.of(laptop, deviceOfAnOldAgent);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy);
        OsUpdatePolicyTurnOnPlan expected = OsUpdatePolicyTurnOnPlan.builder()
                .targets(List.of())
                .notManageableDeviceOsStates(List.of())
                .productTypeNotReportedDeviceOsStates(List.of(deviceOfAnOldAgent))
                .build();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, deviceOsStates, osUpdatePolicies);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan).isEqualTo(expected);
    }

    @Test
    void plan_onlySomeDevicesAsked_policiesCountedOverTheTenantAndOnlyTheAskedDevicesPlaced() {
        // setup
        DeviceOsState kiosk = manageable("machine-kiosk", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState otherKiosk = manageable("machine-kiosk-2", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        OsUpdatePolicy kiosksPolicy =
                policy("policy-kiosks", CREATED_SECOND, List.of("machine-kiosk", "machine-kiosk-2"));
        DeviceOsState asked = manageable("machine-1", ORGANIZATION_WITHOUT_POLICIES, OsProductType.WORKSTATION);
        DeviceOsState notAsked = manageable("machine-2", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        List<DeviceOsState> askedDeviceOsStates = List.of(asked);
        List<DeviceOsState> tenantDeviceOsStates = List.of(laptop, kiosk, otherKiosk, asked, notAsked);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, kiosksPolicy);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(askedDeviceOsStates, tenantDeviceOsStates, osUpdatePolicies);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets()).containsExactly(target(kiosksPolicy, List.of("machine-1")));
    }

    @Test
    void plan_severalDevicesJoinAPolicy_policiesChosenByTheDevicesTheyNameNowNotByTheOnesThePlanAdds() {
        // setup
        DeviceOsState kiosk = manageable("machine-kiosk", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState otherKiosk = manageable("machine-kiosk-2", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        OsUpdatePolicy kiosksPolicy =
                policy("policy-kiosks", CREATED_SECOND, List.of("machine-kiosk", "machine-kiosk-2"));
        DeviceOsState firstNewLaptop = manageable("machine-1", ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState secondNewLaptop = manageable("machine-2", ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState thirdNewLaptop = manageable("machine-3", ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState newLaptopOfAnOrganizationWithoutPolicies =
                manageable("machine-4", ORGANIZATION_WITHOUT_POLICIES, OsProductType.WORKSTATION);
        List<DeviceOsState> deviceOsStates = List.of(laptop, kiosk, otherKiosk, firstNewLaptop, secondNewLaptop,
                thirdNewLaptop, newLaptopOfAnOrganizationWithoutPolicies);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, kiosksPolicy);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, deviceOsStates, osUpdatePolicies);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets()).containsExactly(
                target(laptopsPolicy, List.of("machine-1", "machine-2", "machine-3")),
                target(kiosksPolicy, List.of("machine-4")));
    }

    @Test
    void plan_policyOfTheOldShapeWithoutADeviceList_namesNoDeviceAndIsNotChosen() {
        // setup
        OsUpdatePolicy oldShapePolicy = policy("policy-old", CREATED_FIRST, null);
        List<DeviceOsState> deviceOsStates = List.of(laptop);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(oldShapePolicy);
        List<String> workstationMachineIds = List.of("machine-laptop");
        OsUpdatePolicy workstationsPolicy =
                osUpdateDefaultPolicyFactory.create(OsProductType.WORKSTATION, workstationMachineIds);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, deviceOsStates, osUpdatePolicies);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets())
                .containsExactly(target(workstationsPolicy, workstationMachineIds));
    }

    @Test
    void plan_noDevice_noTargetAndNothingLeftOut() {
        // setup
        List<DeviceOsState> noDeviceOsState = List.of();
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy);
        OsUpdatePolicyTurnOnPlan nothingToDo = emptyPlan();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(noDeviceOsState, noDeviceOsState, osUpdatePolicies);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan).isEqualTo(nothingToDo);
    }

    private static OsUpdatePolicyTurnOnPlan emptyPlan() {
        return OsUpdatePolicyTurnOnPlan.builder()
                .targets(List.of())
                .notManageableDeviceOsStates(List.of())
                .productTypeNotReportedDeviceOsStates(List.of())
                .build();
    }

    private static OsUpdatePolicyTurnOnTarget target(OsUpdatePolicy osUpdatePolicy, List<String> addedMachineIds) {
        return OsUpdatePolicyTurnOnTarget.builder()
                .osUpdatePolicy(osUpdatePolicy)
                .addedMachineIds(addedMachineIds)
                .build();
    }

    private static OsUpdatePolicy policy(String id, Instant createdAt, List<String> machineIds) {
        return OsUpdatePolicy.builder().id(id).name(id).createdAt(createdAt).machineIds(machineIds).build();
    }

    private static DeviceOsState manageable(String machineId, String organizationId, OsProductType osProductType) {
        return deviceOsState(machineId, organizationId, osProductType, OsUpdateManageabilityState.MANAGEABLE);
    }

    private static DeviceOsState notManageable(String machineId, OsProductType osProductType) {
        return deviceOsState(machineId, ORGANIZATION_ID, osProductType, OsUpdateManageabilityState.NOT_MANAGEABLE);
    }

    private static DeviceOsState deviceOsState(String machineId, String organizationId, OsProductType osProductType,
                                               OsUpdateManageabilityState osUpdateManageabilityState) {
        OsUpdateManageability osUpdateManageability =
                OsUpdateManageability.builder().state(osUpdateManageabilityState).build();
        return DeviceOsState.builder()
                .machineId(machineId)
                .platform(OsPlatform.WINDOWS)
                .organizationId(organizationId)
                .osProductType(osProductType)
                .manageability(osUpdateManageability)
                .build();
    }
}
