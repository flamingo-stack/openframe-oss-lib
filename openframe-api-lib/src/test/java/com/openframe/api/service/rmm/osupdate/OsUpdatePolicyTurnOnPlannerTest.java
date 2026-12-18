package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnPlan;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyTurnOnTarget;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyChooser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyTurnOnPlannerTest {

    private static final String ORGANIZATION_ID = "org-1";
    private static final String OTHER_ORGANIZATION_ID = "org-2";
    private static final String ORGANIZATION_WITHOUT_POLICIES = "org-3";
    private static final String NO_ORGANIZATION = null;
    private static final List<String> EVERY_ORGANIZATION = List.of();
    private static final Instant CREATED_FIRST = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant CREATED_SECOND = Instant.parse("2026-10-02T00:00:00Z");
    private static final OsProductType NOT_REPORTED = null;
    private static final OsProductType NO_PRODUCT_TYPE = null;
    private static final List<OsUpdatePolicy> NO_POLICY = List.of();
    private static final OsUpdateIncidentSettings NO_INCIDENT_DEFAULTS = null;

    private final OsUpdateDefaultPolicyFactory osUpdateDefaultPolicyFactory = new OsUpdateDefaultPolicyFactory();
    private final OsUpdatePolicyTurnOnPlanner osUpdatePolicyTurnOnPlanner = new OsUpdatePolicyTurnOnPlanner(
            new OsUpdatePolicyDeviceChecker(), new OsUpdatePolicyChooser(), osUpdateDefaultPolicyFactory);

    private DeviceOsState laptop;
    private DeviceOsState server;
    private OsUpdatePolicy laptopsPolicy;
    private OsUpdatePolicy serversPolicy;

    @BeforeEach
    void setUp() {
        laptop = manageable("machine-laptop", ORGANIZATION_ID, OsProductType.WORKSTATION);
        server = manageable("machine-server", ORGANIZATION_ID, OsProductType.SERVER);
        laptopsPolicy = policy("policy-laptops", CREATED_FIRST, OsProductType.WORKSTATION, List.of(ORGANIZATION_ID));
        serversPolicy = policy("policy-servers", CREATED_SECOND, OsProductType.SERVER, EVERY_ORGANIZATION);
        laptop.setOsUpdatePolicyId("policy-laptops");
        server.setOsUpdatePolicyId("policy-servers");
    }

    @Test
    void plan_devicesWithoutAPolicyAndPoliciesOfTheirProductTypeAndOrganization_eachJoinsThePolicyThatFits() {
        // setup
        OsUpdatePolicy kiosksPolicy = policy("policy-kiosks", CREATED_SECOND, OsProductType.WORKSTATION,
                List.of(OTHER_ORGANIZATION_ID));
        DeviceOsState newLaptop = manageable("machine-3", ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState newServer = manageable("machine-4", OTHER_ORGANIZATION_ID, OsProductType.SERVER);
        DeviceOsState newKiosk = manageable("machine-5", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState otherNewLaptop = manageable("machine-6", ORGANIZATION_ID, OsProductType.WORKSTATION);
        List<DeviceOsState> deviceOsStates = List.of(laptop, server, newLaptop, newServer, newKiosk, otherNewLaptop);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, serversPolicy, kiosksPolicy);
        OsUpdatePolicyTurnOnPlan expected = OsUpdatePolicyTurnOnPlan.builder()
                .targets(List.of(
                        target(laptopsPolicy, List.of("machine-3", "machine-6")),
                        target(serversPolicy, List.of("machine-4")),
                        target(kiosksPolicy, List.of("machine-5"))))
                .notManageableDeviceOsStates(List.of())
                .productTypeNotReportedDeviceOsStates(List.of())
                .build();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, osUpdatePolicies, NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan).isEqualTo(expected);
    }

    @Test
    void plan_noPolicyAndIncidentDefaultsOfTheTenant_newPolicyStartsWithThem() {
        // setup
        OsUpdateIncidentSettings incidentDefaults = OsUpdateIncidentSettings.builder()
                .createIncident(true)
                .severity(OsUpdateIncidentSeverity.HIGH)
                .build();
        DeviceOsState newLaptop = manageable("machine-1", ORGANIZATION_ID, OsProductType.WORKSTATION);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(List.of(newLaptop), NO_POLICY, incidentDefaults);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets())
                .extracting(target -> target.getOsUpdatePolicy().getIncidentSettings())
                .containsExactly(incidentDefaults);
    }

    @Test
    void plan_noPolicy_newDefaultPoliciesOfEveryOrganizationTheWorkstationsBeforeTheServers() {
        // setup
        DeviceOsState newServer = manageable("machine-1", ORGANIZATION_ID, OsProductType.SERVER);
        DeviceOsState newLaptop = manageable("machine-2", ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState newLaptopOfAnotherOrganization =
                manageable("machine-3", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        List<DeviceOsState> deviceOsStates = List.of(newServer, newLaptop, newLaptopOfAnotherOrganization);
        List<String> workstationMachineIds = List.of("machine-2", "machine-3");
        List<String> serverMachineIds = List.of("machine-1");
        OsUpdatePolicy workstationsPolicy = 
                osUpdateDefaultPolicyFactory.create(OsProductType.WORKSTATION, NO_INCIDENT_DEFAULTS);
        OsUpdatePolicy newServersPolicy = 
                osUpdateDefaultPolicyFactory.create(OsProductType.SERVER, NO_INCIDENT_DEFAULTS);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan = osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, NO_POLICY,
                NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets()).containsExactly(
                target(workstationsPolicy, workstationMachineIds), target(newServersPolicy, serverMachineIds));
    }

    @Test
    void plan_storedAndNewTargets_storedPoliciesInTheOrderGivenThenTheNewOnes() {
        // setup
        OsUpdatePolicy kiosksPolicy = policy("policy-kiosks", CREATED_FIRST, OsProductType.WORKSTATION,
                List.of(OTHER_ORGANIZATION_ID));
        DeviceOsState newServer = manageable("machine-1", ORGANIZATION_ID, OsProductType.SERVER);
        DeviceOsState newKiosk = manageable("machine-2", OTHER_ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState newLaptop = manageable("machine-3", ORGANIZATION_ID, OsProductType.WORKSTATION);
        List<DeviceOsState> deviceOsStates = List.of(laptop, newServer, newKiosk, newLaptop);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, kiosksPolicy);
        List<String> serverMachineIds = List.of("machine-1");
        OsUpdatePolicy newServersPolicy = 
                osUpdateDefaultPolicyFactory.create(OsProductType.SERVER, NO_INCIDENT_DEFAULTS);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, osUpdatePolicies, NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets()).containsExactly(
                target(laptopsPolicy, List.of("machine-3")),
                target(kiosksPolicy, List.of("machine-2")),
                target(newServersPolicy, serverMachineIds));
    }

    @Test
    void plan_policyOfItsOrganizationAndPolicyOfEveryOrganization_eachDeviceJoinsTheOneOfItsOrganizationFirst() {
        // setup
        OsUpdatePolicy workstationsOfEveryOrganization = policy("policy-every", CREATED_FIRST,
                OsProductType.WORKSTATION, EVERY_ORGANIZATION);
        DeviceOsState newLaptop = manageable("machine-1", ORGANIZATION_ID, OsProductType.WORKSTATION);
        DeviceOsState newLaptopOfAnotherOrganization =
                manageable("machine-2", ORGANIZATION_WITHOUT_POLICIES, OsProductType.WORKSTATION);
        DeviceOsState newLaptopInNoOrganization = manageable("machine-3", NO_ORGANIZATION, OsProductType.WORKSTATION);
        List<DeviceOsState> deviceOsStates =
                List.of(newLaptop, newLaptopOfAnotherOrganization, newLaptopInNoOrganization);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(workstationsOfEveryOrganization, laptopsPolicy);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, osUpdatePolicies, NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets()).containsExactly(
                target(workstationsOfEveryOrganization, List.of("machine-2", "machine-3")),
                target(laptopsPolicy, List.of("machine-1")));
    }

    @Test
    void plan_onlyAPolicyOfAnotherOrganizationOfTheProductType_newDefaultPolicyForTheDevicesItDoesNotTake() {
        // setup
        DeviceOsState newLaptopOfAnotherOrganization =
                manageable("machine-1", ORGANIZATION_WITHOUT_POLICIES, OsProductType.WORKSTATION);
        DeviceOsState newLaptopInNoOrganization = manageable("machine-2", NO_ORGANIZATION, OsProductType.WORKSTATION);
        List<DeviceOsState> deviceOsStates = List.of(laptop, newLaptopOfAnotherOrganization, newLaptopInNoOrganization);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy);
        List<String> workstationMachineIds = List.of("machine-1", "machine-2");
        OsUpdatePolicy workstationsPolicy = 
                osUpdateDefaultPolicyFactory.create(OsProductType.WORKSTATION, NO_INCIDENT_DEFAULTS);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, osUpdatePolicies, NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets())
                .containsExactly(target(workstationsPolicy, workstationMachineIds));
    }

    @Test
    void plan_policyWithoutAProductType_takesNoDeviceAndANewDefaultPolicyIsMade() {
        // setup
        OsUpdatePolicy policyWithoutAProductType = policy("policy-old", CREATED_FIRST, NO_PRODUCT_TYPE,
                EVERY_ORGANIZATION);
        laptop.setOsUpdatePolicyId("policy-old");
        DeviceOsState newLaptop = manageable("machine-1", ORGANIZATION_ID, OsProductType.WORKSTATION);
        List<DeviceOsState> deviceOsStates = List.of(laptop, newLaptop);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(policyWithoutAProductType);
        List<String> workstationMachineIds = List.of("machine-1");
        OsUpdatePolicy workstationsPolicy = 
                osUpdateDefaultPolicyFactory.create(OsProductType.WORKSTATION, NO_INCIDENT_DEFAULTS);

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, osUpdatePolicies, NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan.getTargets())
                .containsExactly(target(workstationsPolicy, workstationMachineIds));
    }

    @Test
    void plan_devicesAPolicyAlreadyNames_inNoneOfTheLists() {
        // setup
        DeviceOsState namedNotManageable = notManageable("machine-2", OsProductType.WORKSTATION);
        DeviceOsState namedWithoutAProductType = manageable("machine-3", ORGANIZATION_ID, NOT_REPORTED);
        DeviceOsState namedServer = manageable("machine-4", ORGANIZATION_ID, OsProductType.SERVER);
        OsUpdatePolicy osUpdatePolicy = policy("policy-1", CREATED_FIRST, OsProductType.WORKSTATION,
                EVERY_ORGANIZATION);
        laptop.setOsUpdatePolicyId("policy-1");
        namedNotManageable.setOsUpdatePolicyId("policy-1");
        namedWithoutAProductType.setOsUpdatePolicyId("policy-1");
        namedServer.setOsUpdatePolicyId("policy-1");
        List<DeviceOsState> deviceOsStates =
                List.of(laptop, namedNotManageable, namedWithoutAProductType, namedServer);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(osUpdatePolicy);
        OsUpdatePolicyTurnOnPlan nothingToDo = emptyPlan();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, osUpdatePolicies, NO_INCIDENT_DEFAULTS);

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
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy);
        OsUpdatePolicyTurnOnPlan expected = OsUpdatePolicyTurnOnPlan.builder()
                .targets(List.of())
                .notManageableDeviceOsStates(deviceOsStates)
                .productTypeNotReportedDeviceOsStates(List.of())
                .build();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, osUpdatePolicies, NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan).isEqualTo(expected);
    }

    @Test
    void plan_manageableDeviceWhoseAgentCannotInstallOsUpdates_leftOutAsNotManageable() {
        // setup
        DeviceOsState laptopOfAnOldAgent = manageable("machine-1", ORGANIZATION_ID, OsProductType.WORKSTATION);
        laptopOfAnOldAgent.setOsUpdateInstall(null);
        List<DeviceOsState> deviceOsStates = List.of(laptopOfAnOldAgent);
        OsUpdatePolicyTurnOnPlan expected = OsUpdatePolicyTurnOnPlan.builder()
                .targets(List.of())
                .notManageableDeviceOsStates(deviceOsStates)
                .productTypeNotReportedDeviceOsStates(List.of())
                .build();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, List.of(laptopsPolicy), NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan).isEqualTo(expected);
    }

    @Test
    void plan_manageableDeviceThatDoesNotReportItsProductType_leftOutAsProductTypeNotReported() {
        // setup
        DeviceOsState deviceOfAnOldAgent = manageable("machine-1", ORGANIZATION_ID, NOT_REPORTED);
        OsUpdatePolicy policyWithoutAProductType = policy("policy-old", CREATED_FIRST, NO_PRODUCT_TYPE,
                EVERY_ORGANIZATION);
        List<DeviceOsState> deviceOsStates = List.of(laptop, deviceOfAnOldAgent);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy, policyWithoutAProductType);
        OsUpdatePolicyTurnOnPlan expected = OsUpdatePolicyTurnOnPlan.builder()
                .targets(List.of())
                .notManageableDeviceOsStates(List.of())
                .productTypeNotReportedDeviceOsStates(List.of(deviceOfAnOldAgent))
                .build();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, osUpdatePolicies, NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan).isEqualTo(expected);
    }

    @Test
    void plan_deviceOfAPolicyThatIsNotAmongThoseGiven_inNoneOfTheLists() {
        // setup
        laptop.setOsUpdatePolicyId("policy-gone");
        List<DeviceOsState> deviceOsStates = List.of(laptop);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy);
        OsUpdatePolicyTurnOnPlan nothingToDo = emptyPlan();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(deviceOsStates, osUpdatePolicies, NO_INCIDENT_DEFAULTS);

        // verifications
        assertThat(osUpdatePolicyTurnOnPlan).isEqualTo(nothingToDo);
    }

    @Test
    void plan_noDevice_noTargetAndNothingLeftOut() {
        // setup
        List<DeviceOsState> noDeviceOsState = List.of();
        List<OsUpdatePolicy> osUpdatePolicies = List.of(laptopsPolicy);
        OsUpdatePolicyTurnOnPlan nothingToDo = emptyPlan();

        // execution
        OsUpdatePolicyTurnOnPlan osUpdatePolicyTurnOnPlan =
                osUpdatePolicyTurnOnPlanner.plan(noDeviceOsState, osUpdatePolicies, NO_INCIDENT_DEFAULTS);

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

    private static OsUpdatePolicy policy(String id, Instant createdAt, OsProductType osProductType,
                                         List<String> organizationIds) {
        return OsUpdatePolicy.builder()
                .id(id)
                .name(id)
                .createdAt(createdAt)
                .osProductType(osProductType)
                .organizationIds(organizationIds)
                .build();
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
                .osUpdateInstall(true)
                .build();
    }
}
