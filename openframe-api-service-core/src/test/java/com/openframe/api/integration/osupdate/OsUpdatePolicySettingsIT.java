package com.openframe.api.integration.osupdate;

import com.mongodb.client.model.Filters;
import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAssignableDevicesScope;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyResponse;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.integration.BaseMongoIntegrationTest;
import com.openframe.api.integration.support.DeviceOsReadTestApplication;
import com.openframe.api.mapper.GraphQLDeviceMapper;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyService;
import com.openframe.data.document.device.Machine;
import graphql.ExecutionResult;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.openframe.api.integration.support.DeviceOsReadTestApplication.TENANT_ID;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = DeviceOsReadTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "openframe.rmm.os-update.enabled=true",
                "openframe.tenant-isolation.enabled=true"
        })
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class OsUpdatePolicySettingsIT extends BaseMongoIntegrationTest {

    private static final String POLICIES = "os_update_policies";
    private static final String MACHINES = "machines";
    private static final String OS_STATES = "device_os_states";
    private static final String SETTINGS = "os_update_settings";
    private static final String OWN_MACHINES = "os-policy-it-";
    private static final String FIRST_MACHINE_ID = OWN_MACHINES + "windows-1";
    private static final String SECOND_MACHINE_ID = OWN_MACHINES + "windows-2";
    private static final String THIRD_MACHINE_ID = OWN_MACHINES + "windows-3";
    private static final String MAC_MACHINE_ID = OWN_MACHINES + "mac";
    private static final String DELETED_MACHINE_ID = OWN_MACHINES + "deleted";
    private static final String OTHER_TENANT_MACHINE_ID = OWN_MACHINES + "of-tenant-b";
    private static final String UNKNOWN_MACHINE_ID = OWN_MACHINES + "unknown";
    private static final String NOT_MANAGEABLE_MACHINE_ID = OWN_MACHINES + "not-manageable";
    private static final String NO_REPORT_MACHINE_ID = OWN_MACHINES + "no-report";

    private static final OsUpdatePolicyAssignableDevicesScope NO_POLICY_ONLY =
            OsUpdatePolicyAssignableDevicesScope.builder().build();
    private static final String POLICY_FIELDS = """
            id name enabled restartDeadlineSeconds restartCountdownSeconds
            installWindow { daysOfWeek fromTime toTime }
            daysAfterRelease
            incidentSettings { createIncident severity createTicket }
            machineIds deviceCount
            """;
    private static final String CREATE = """
            mutation($input: OsUpdatePolicyInput!, $allAssignableDevices: OsUpdatePolicyAllAssignableDevicesInput) {
              createOsUpdatePolicy(input: $input, allAssignableDevices: $allAssignableDevices) { %s }
            }
            """.formatted(POLICY_FIELDS);
    private static final String UPDATE = """
            mutation($id: ID!, $input: OsUpdatePolicyInput!, $allAssignableDevices: OsUpdatePolicyAllAssignableDevicesInput) {
              updateOsUpdatePolicy(id: $id, input: $input, allAssignableDevices: $allAssignableDevices) { %s }
            }
            """.formatted(POLICY_FIELDS);
    private static final String ADD_DEVICES = """
            mutation($id: ID!, $machineIds: [String!]!) {
              addDevicesToOsUpdatePolicy(id: $id, machineIds: $machineIds) { %s }
            }
            """.formatted(POLICY_FIELDS);
    private static final String MOVE_DEVICES = """
            mutation($id: ID!, $machineIds: [String!]!) {
              addDevicesToOsUpdatePolicy(id: $id, machineIds: $machineIds, moveDevices: true) { %s }
            }
            """.formatted(POLICY_FIELDS);
    private static final String REMOVE_DEVICES = """
            mutation($id: ID!, $machineIds: [String!]!) {
              removeDevicesFromOsUpdatePolicy(id: $id, machineIds: $machineIds) { %s }
            }
            """.formatted(POLICY_FIELDS);
    private static final String READ = """
            query($id: ID!) {
              osUpdatePolicy(id: $id) { %s }
            }
            """.formatted(POLICY_FIELDS);
    private static final String DEVICE_COUNTS = """
            query($organizationIds: [String!]) {
              osUpdatePolicyDeviceCounts(organizationIds: $organizationIds) {
                deviceCount enabledPolicyDeviceCount enabledPolicyCount disabledPolicyDeviceCount
                noPolicyDeviceCount notManageableDeviceCount
              }
            }
            """;
    private static final String SAVE_SETTINGS = """
            mutation($input: OsUpdateSettingsInput!) {
              updateOsUpdateSettings(input: $input) {
                addNewDevicesAutomatically incidentDefaults { createIncident severity createTicket }
              }
            }
            """;
    private static final String TURN_ON_FOR_ALL = """
            mutation {
              turnOnOsUpdatePolicies { %s }
            }
            """.formatted(POLICY_FIELDS);
    private static final String TURN_ON_PREVIEW = """
            query {
              osUpdatePolicyTurnOnPreview { notManageableDevices { machineId reasons } }
            }
            """;
    private static final String LIST = """
            query {
              osUpdatePolicies { %s }
            }
            """.formatted(POLICY_FIELDS);
    @Autowired
    private DgsQueryExecutor queryExecutor;

    @Autowired
    private MongoTemplate mongoTemplate;

    // The harness mocks the GraphQL device mapper, so the assignable devices and their filters are asked of the
    // service, and assignedDevices of a policy is not asked at all.
    @Autowired
    private OsUpdatePolicyService osUpdatePolicyService;

    @Autowired
    private GraphQLDeviceMapper graphQLDeviceMapper;

    @BeforeEach
    void storeTheMachinesAndRemoveThePolicies() {
        mapAllAssignableDevicesAsTheRealMapperDoes();
        mongoTemplate.getCollection(POLICIES).deleteMany(new Document());
        mongoTemplate.getCollection(SETTINGS).deleteMany(new Document());
        mongoTemplate.getCollection(MACHINES).deleteMany(Filters.regex("machineId", "^" + OWN_MACHINES));
        mongoTemplate.getCollection(OS_STATES).deleteMany(Filters.regex("machineId", "^" + OWN_MACHINES));
        saveMachine(FIRST_MACHINE_ID, TENANT_ID, "WINDOWS", "ONLINE");
        saveMachine(SECOND_MACHINE_ID, TENANT_ID, "WINDOWS", "OFFLINE");
        saveMachine(THIRD_MACHINE_ID, TENANT_ID, "WINDOWS", "ONLINE");
        saveMachine(MAC_MACHINE_ID, TENANT_ID, "MAC_OS", "ONLINE");
        saveMachine(DELETED_MACHINE_ID, TENANT_ID, "WINDOWS", "DELETED");
        saveMachine(OTHER_TENANT_MACHINE_ID, "tenant-b", "WINDOWS", "ONLINE");
        saveMachine(NOT_MANAGEABLE_MACHINE_ID, TENANT_ID, "WINDOWS", "ONLINE");
        saveMachine(NO_REPORT_MACHINE_ID, TENANT_ID, "WINDOWS", "ONLINE");
        saveOsState(FIRST_MACHINE_ID, TENANT_ID, "WINDOWS", "MANAGEABLE");
        saveOsState(SECOND_MACHINE_ID, TENANT_ID, "WINDOWS", "MANAGEABLE");
        saveOsState(THIRD_MACHINE_ID, TENANT_ID, "WINDOWS", "MANAGEABLE");
        saveOsState(MAC_MACHINE_ID, TENANT_ID, "MACOS", "MANAGEABLE");
        saveOsState(OTHER_TENANT_MACHINE_ID, "tenant-b", "WINDOWS", "MANAGEABLE");
        saveOsState(NOT_MANAGEABLE_MACHINE_ID, TENANT_ID, "WINDOWS", "NOT_MANAGEABLE");
    }

    @Test
    void policyCreatedWithEverySetting_readBackAsItWasSaved() {
        // setup
        Map<String, Object> installWindow = Map.of(
                "daysOfWeek", List.of("FRIDAY", "SATURDAY"), "fromTime", "22:00", "toTime", "06:00");
        Map<String, Object> input = new HashMap<>(input("Servers", FIRST_MACHINE_ID, SECOND_MACHINE_ID));
        input.put("enabled", true);
        input.put("restartDeadlineSeconds", 86_400);
        input.put("restartCountdownSeconds", 300);
        input.put("installWindow", installWindow);
        input.put("daysAfterRelease", 7);
        Map<String, Object> incidentSettings = Map.of("createIncident", true, "severity", "HIGH", "createTicket", true);
        input.put("incidentSettings", incidentSettings);

        // execution
        ExecutionResult created = queryExecutor.execute(CREATE, Map.of("input", input));

        // verifications
        assertThat(created.getErrors()).isEmpty();
        Map<String, Object> createdPolicy = policy(created, "createOsUpdatePolicy");
        ExecutionResult read = queryExecutor.execute(READ, Map.of("id", createdPolicy.get("id")));
        assertThat(read.getErrors()).isEmpty();
        Map<String, Object> readPolicy = policy(read, "osUpdatePolicy");
        assertThat(readPolicy).isEqualTo(createdPolicy);
        assertThat(readPolicy)
                .containsEntry("name", "Servers")
                .containsEntry("enabled", true)
                .containsEntry("restartCountdownSeconds", 300)
                .containsEntry("installWindow", installWindow)
                .containsEntry("daysAfterRelease", 7)
                .containsEntry("incidentSettings", incidentSettings)
                .containsEntry("machineIds", List.of(FIRST_MACHINE_ID, SECOND_MACHINE_ID));
        assertThat(((Number) readPolicy.get("restartDeadlineSeconds")).longValue()).isEqualTo(86_400L);
    }

    @Test
    void policyCreatedWithItsNameAndDevicesOnly_autoUpdateOffAndNoOtherSetting() {
        // setup
        Map<String, Object> input = input("Servers", FIRST_MACHINE_ID);

        // execution
        ExecutionResult created = queryExecutor.execute(CREATE, Map.of("input", input));

        // verifications
        assertThat(created.getErrors()).isEmpty();
        Map<String, Object> createdPolicy = policy(created, "createOsUpdatePolicy");
        assertThat(createdPolicy)
                .containsEntry("enabled", false)
                .containsEntry("restartDeadlineSeconds", null)
                .containsEntry("restartCountdownSeconds", null)
                .containsEntry("installWindow", null)
                .containsEntry("daysAfterRelease", 0);
        Map<String, Object> incidentSettingsOff = new HashMap<>();
        incidentSettingsOff.put("createIncident", false);
        incidentSettingsOff.put("severity", null);
        incidentSettingsOff.put("createTicket", false);
        assertThat(createdPolicy).containsEntry("incidentSettings", incidentSettingsOff);
    }

    @Test
    void policyWithAnIncidentWithoutSeverityOrATicketWithoutAnIncident_refusedNamingTheField() {
        // setup
        Map<String, Object> incidentInput = new HashMap<>(input("Servers", FIRST_MACHINE_ID));
        incidentInput.put("incidentSettings", Map.of("createIncident", true));
        Map<String, Object> ticketInput = new HashMap<>(input("Servers", FIRST_MACHINE_ID));
        ticketInput.put("incidentSettings", Map.of("createTicket", true));

        // execution
        ExecutionResult incidentWithoutSeverity = queryExecutor.execute(CREATE, Map.of("input", incidentInput));
        ExecutionResult ticketWithoutIncident = queryExecutor.execute(CREATE, Map.of("input", ticketInput));

        // verifications
        assertError(incidentWithoutSeverity, "VALIDATION_ERROR",
                "incidentSettings.severity must be set when createIncident is true");
        assertError(ticketWithoutIncident, "VALIDATION_ERROR",
                "incidentSettings.createTicket must be false when createIncident is false");
        assertThat(mongoTemplate.getCollection(POLICIES).countDocuments()).isZero();
    }

    @Test
    void policyWithSettingsOutOfRange_refusedNamingEachOfThem() {
        // setup
        Map<String, Object> installWindow = Map.of(
                "daysOfWeek", List.of("MONDAY", "MONDAY"), "fromTime", "25:00", "toTime", "06:00");
        Map<String, Object> input = new HashMap<>(input("Servers", FIRST_MACHINE_ID));
        input.put("restartDeadlineSeconds", 2_592_001);
        input.put("installWindow", installWindow);
        input.put("daysAfterRelease", 366);

        // execution
        ExecutionResult created = queryExecutor.execute(CREATE, Map.of("input", input));

        // verifications
        assertError(created, "VALIDATION_ERROR",
                "restartDeadlineSeconds must be from 1 up to 2592000 (30 days)",
                "restartCountdownSeconds must be set when restartDeadlineSeconds is set",
                "installWindow.daysOfWeek must not list a day twice",
                "installWindow.fromTime must be a time as HH:mm",
                "daysAfterRelease must be from 0 up to 365");
        assertThat(mongoTemplate.getCollection(POLICIES).countDocuments()).isZero();
    }

    @Test
    void policyNamingDevicesItCannotTake_refusedNamingThem() {
        // setup
        Map<String, Object> input = input("Servers", FIRST_MACHINE_ID, UNKNOWN_MACHINE_ID, DELETED_MACHINE_ID,
                OTHER_TENANT_MACHINE_ID, MAC_MACHINE_ID, NOT_MANAGEABLE_MACHINE_ID, NO_REPORT_MACHINE_ID);

        // execution
        ExecutionResult created = queryExecutor.execute(CREATE, Map.of("input", input));

        // verifications
        assertError(created, "VALIDATION_ERROR",
                "machineIds names devices a policy cannot take: %s, %s, %s, %s, %s, %s"
                        .formatted(UNKNOWN_MACHINE_ID, DELETED_MACHINE_ID, OTHER_TENANT_MACHINE_ID,
                                MAC_MACHINE_ID, NOT_MANAGEABLE_MACHINE_ID, NO_REPORT_MACHINE_ID));
        assertThat(mongoTemplate.getCollection(POLICIES).countDocuments()).isZero();
    }

    @Test
    void policyNamingADeviceOfAnotherPolicy_refusedNamingTheDeviceAndThatPolicy() {
        // setup
        create(input("Servers", FIRST_MACHINE_ID, SECOND_MACHINE_ID));
        Map<String, Object> input = input("Kiosks", SECOND_MACHINE_ID, THIRD_MACHINE_ID);

        // execution
        ExecutionResult created = queryExecutor.execute(CREATE, Map.of("input", input));

        // verifications
        assertError(created, "OS_UPDATE_POLICY_CONFLICT",
                "The policy 'Servers' already names the devices " + SECOND_MACHINE_ID);
        assertThat(mongoTemplate.getCollection(POLICIES).countDocuments()).isEqualTo(1);
    }

    @Test
    void policyUpdatedKeepingDevicesThatAreDeletedOrNotManageableSince_savedWithTheNewSettings() {
        // setup
        Map<String, Object> createdPolicy = create(input("Servers", FIRST_MACHINE_ID, SECOND_MACHINE_ID));
        mongoTemplate.getCollection(MACHINES).updateOne(
                Filters.eq("machineId", SECOND_MACHINE_ID), new Document("$set", new Document("status", "DELETED")));
        mongoTemplate.getCollection(OS_STATES).updateOne(Filters.eq("machineId", SECOND_MACHINE_ID),
                new Document("$set", new Document("manageability.state", "NOT_MANAGEABLE")));
        Map<String, Object> input = new HashMap<>(input("Servers", SECOND_MACHINE_ID, THIRD_MACHINE_ID));
        input.put("enabled", true);

        // execution
        ExecutionResult updated = queryExecutor.execute(UPDATE, Map.of("id", createdPolicy.get("id"), "input", input));

        // verifications
        assertThat(updated.getErrors()).isEmpty();
        assertThat(policy(updated, "updateOsUpdatePolicy"))
                .containsEntry("enabled", true)
                .containsEntry("machineIds", List.of(SECOND_MACHINE_ID, THIRD_MACHINE_ID));
    }

    @Test
    void policyUpdatedTakingADeviceOfAnotherPolicy_refused() {
        // setup
        create(input("Servers", FIRST_MACHINE_ID));
        Map<String, Object> kiosksPolicy = create(input("Kiosks", SECOND_MACHINE_ID));
        Map<String, Object> input = input("Kiosks", SECOND_MACHINE_ID, FIRST_MACHINE_ID);

        // execution
        ExecutionResult updated = queryExecutor.execute(UPDATE, Map.of("id", kiosksPolicy.get("id"), "input", input));

        // verifications
        assertError(updated, "OS_UPDATE_POLICY_CONFLICT",
                "The policy 'Servers' already names the devices " + FIRST_MACHINE_ID);
    }

    @Test
    void devicesAddedToAPolicy_theNewOneJoinsTheDevicesItNamesAndItsSettingsStay() {
        // setup
        Map<String, Object> input = new HashMap<>(input("Servers", FIRST_MACHINE_ID));
        input.put("enabled", true);
        input.put("daysAfterRelease", 7);
        Map<String, Object> createdPolicy = create(input);

        // execution
        ExecutionResult added = queryExecutor.execute(ADD_DEVICES,
                Map.of("id", createdPolicy.get("id"), "machineIds", List.of(FIRST_MACHINE_ID, SECOND_MACHINE_ID)));

        // verifications
        assertThat(added.getErrors()).isEmpty();
        Map<String, Object> expectedPolicy = new HashMap<>(createdPolicy);
        expectedPolicy.put("machineIds", List.of(FIRST_MACHINE_ID, SECOND_MACHINE_ID));
        expectedPolicy.put("deviceCount", 2);
        assertThat(policy(added, "addDevicesToOsUpdatePolicy")).isEqualTo(expectedPolicy);
        ExecutionResult read = queryExecutor.execute(READ, Map.of("id", createdPolicy.get("id")));
        assertThat(policy(read, "osUpdatePolicy")).isEqualTo(expectedPolicy);
    }

    @Test
    void devicesRemovedFromAPolicy_onlyTheOneItNamesLeavesAndItsSettingsStay() {
        // setup
        Map<String, Object> createdPolicy = create(input("Servers", FIRST_MACHINE_ID, SECOND_MACHINE_ID));

        // execution
        ExecutionResult removed = queryExecutor.execute(REMOVE_DEVICES,
                Map.of("id", createdPolicy.get("id"), "machineIds", List.of(SECOND_MACHINE_ID, THIRD_MACHINE_ID)));

        // verifications
        assertThat(removed.getErrors()).isEmpty();
        Map<String, Object> expectedPolicy = new HashMap<>(createdPolicy);
        expectedPolicy.put("machineIds", List.of(FIRST_MACHINE_ID));
        expectedPolicy.put("deviceCount", 1);
        assertThat(policy(removed, "removeDevicesFromOsUpdatePolicy")).isEqualTo(expectedPolicy);
        Document secondOsState = mongoTemplate.getCollection(OS_STATES)
                .find(Filters.eq("machineId", SECOND_MACHINE_ID)).first();
        assertThat(secondOsState.get("osUpdatePolicyId")).isNull();
    }

    @Test
    void deviceOfAnotherPolicyAddedToAPolicy_refusedNamingTheDeviceAndThatPolicy() {
        // setup
        create(input("Servers", FIRST_MACHINE_ID));
        Map<String, Object> kiosksPolicy = create(input("Kiosks", SECOND_MACHINE_ID));

        // execution
        ExecutionResult added = queryExecutor.execute(ADD_DEVICES,
                Map.of("id", kiosksPolicy.get("id"), "machineIds", List.of(THIRD_MACHINE_ID, FIRST_MACHINE_ID)));

        // verifications
        assertError(added, "OS_UPDATE_POLICY_CONFLICT",
                "The policy 'Servers' already names the devices " + FIRST_MACHINE_ID);
        ExecutionResult read = queryExecutor.execute(READ, Map.of("id", kiosksPolicy.get("id")));
        assertThat(policy(read, "osUpdatePolicy")).containsEntry("machineIds", List.of(SECOND_MACHINE_ID));
    }

    @Test
    void policyReadByAnIdTheTenantHasNoPolicyOf_nullWithoutAnError() {
        // execution
        ExecutionResult read = queryExecutor.execute(READ, Map.of("id", "999999"));

        // verifications
        assertThat(read.getErrors()).isEmpty();
        assertThat(read.<Map<String, Object>>getData()).containsEntry("osUpdatePolicy", null);
    }

    @Test
    void policyOfTheOldShapeStored_listedWithNoDeviceAndNoSetting() {
        // setup
        saveOldShapePolicy();

        // execution
        ExecutionResult listed = queryExecutor.execute(LIST);

        // verifications
        assertThat(listed.getErrors()).isEmpty();
        List<Map<String, Object>> policies = listed.<Map<String, List<Map<String, Object>>>>getData()
                .get("osUpdatePolicies");
        assertThat(policies).singleElement().satisfies(oldShapePolicy -> assertThat(oldShapePolicy)
                .containsEntry("name", "Old shape")
                .containsEntry("enabled", false)
                .containsEntry("installWindow", null)
                .containsEntry("machineIds", List.of())
                .containsEntry("deviceCount", 0));
    }

    @Test
    void policyCreatedWithAllAssignableDevices_everyDeviceNoPolicyNamesThatMatchesTheSearchJoinsIt() {
        // setup
        create(input("Servers", FIRST_MACHINE_ID));
        Map<String, Object> allAssignableDevices = Map.of("search", OWN_MACHINES);
        Map<String, Object> input = input("Kiosks");

        // execution
        ExecutionResult created = queryExecutor.execute(
                CREATE, Map.of("input", input, "allAssignableDevices", allAssignableDevices));

        // verifications
        assertThat(created.getErrors()).isEmpty();
        Map<String, Object> createdPolicy = policy(created, "createOsUpdatePolicy");
        assertThat(createdPolicy.get("machineIds")).asInstanceOf(InstanceOfAssertFactories.LIST)
                .containsExactlyInAnyOrder(SECOND_MACHINE_ID, THIRD_MACHINE_ID);
        assertThat(createdPolicy).containsEntry("deviceCount", 2);
        Document storedPolicy = mongoTemplate.getCollection(POLICIES).find(Filters.eq("name", "Kiosks")).first();
        assertThat(storedPolicy).doesNotContainKey("allAssignableDevices");
    }

    @Test
    void policyCreatedWithAllAssignableDevicesOfAnOrganizationAndAStatus_onlyThoseJoinTheGivenDevicesEachOnce() {
        // setup
        moveToOrganization("org-1", FIRST_MACHINE_ID, SECOND_MACHINE_ID, MAC_MACHINE_ID);
        Map<String, Object> filter = Map.of("organizationIds", List.of("org-1"), "statuses", List.of("OFFLINE"));
        Map<String, Object> allAssignableDevices = Map.of("filter", filter, "search", OWN_MACHINES);
        Map<String, Object> input = input("Servers", THIRD_MACHINE_ID, SECOND_MACHINE_ID);

        // execution
        ExecutionResult created = queryExecutor.execute(
                CREATE, Map.of("input", input, "allAssignableDevices", allAssignableDevices));

        // verifications
        assertThat(created.getErrors()).isEmpty();
        assertThat(policy(created, "createOsUpdatePolicy"))
                .containsEntry("machineIds", List.of(THIRD_MACHINE_ID, SECOND_MACHINE_ID))
                .containsEntry("deviceCount", 2);
    }

    @Test
    void policyCreatedWithAllAssignableDevicesThatMatchNoDeviceAndNoGivenDevice_refusedAsNamingNoDevice() {
        // setup
        Map<String, Object> allAssignableDevices = Map.of("search", UNKNOWN_MACHINE_ID);
        Map<String, Object> input = input("Servers");

        // execution
        ExecutionResult created = queryExecutor.execute(
                CREATE, Map.of("input", input, "allAssignableDevices", allAssignableDevices));

        // verifications
        assertError(created, "VALIDATION_ERROR",
                "allAssignableDevices matches no device and machineIds is empty: the policy would name no device");
        assertThat(mongoTemplate.getCollection(POLICIES).countDocuments()).isZero();
    }

    @Test
    void policyCreatedWithAllAssignableDevicesOfAnMdmState_onlyThePcsInThatStateJoinIt() {
        // setup
        mongoTemplate.getCollection(MACHINES).updateOne(Filters.eq("machineId", THIRD_MACHINE_ID),
                new Document("$set", new Document("lock.state", "LOCKED")));
        Map<String, Object> filter = Map.of("mdmStatuses", List.of("LOCKED"));
        Map<String, Object> allAssignableDevices = Map.of("filter", filter, "search", OWN_MACHINES);
        Map<String, Object> input = input("Kiosks");

        // execution
        ExecutionResult created = queryExecutor.execute(
                CREATE, Map.of("input", input, "allAssignableDevices", allAssignableDevices));

        // verifications
        assertThat(created.getErrors()).isEmpty();
        Map<String, Object> createdPolicy = policy(created, "createOsUpdatePolicy");
        assertThat(createdPolicy.get("machineIds")).asInstanceOf(InstanceOfAssertFactories.LIST)
                .containsExactly(THIRD_MACHINE_ID);
    }

    @Test
    void policyUpdatedWithAllAssignableDevices_theyJoinTheDevicesItKeepsAndNoDeviceOfAnotherPolicy() {
        // setup
        create(input("Servers", FIRST_MACHINE_ID));
        Map<String, Object> kiosksPolicy = create(input("Kiosks", SECOND_MACHINE_ID));
        Map<String, Object> allAssignableDevices = Map.of("search", OWN_MACHINES);
        Map<String, Object> input = input("Kiosks", SECOND_MACHINE_ID);

        // execution
        ExecutionResult updated = queryExecutor.execute(UPDATE,
                Map.of("id", kiosksPolicy.get("id"), "input", input, "allAssignableDevices", allAssignableDevices));

        // verifications
        assertThat(updated.getErrors()).isEmpty();
        assertThat(policy(updated, "updateOsUpdatePolicy"))
                .containsEntry("machineIds", List.of(SECOND_MACHINE_ID, THIRD_MACHINE_ID))
                .containsEntry("deviceCount", 2);
    }

    @Test
    void incidentDefaultsSaved_turnOnForAllMakesTheNewPolicyWithThem() {
        // setup
        mongoTemplate.getCollection(OS_STATES).updateOne(Filters.eq("machineId", FIRST_MACHINE_ID),
                new Document("$set", new Document("osProductType", "WORKSTATION")));
        Map<String, Object> incidentDefaults = Map.of("createIncident", true, "severity", "HIGH");
        Map<String, Object> settingsInput =
                Map.of("addNewDevicesAutomatically", true, "incidentDefaults", incidentDefaults);
        ExecutionResult saved = queryExecutor.execute(SAVE_SETTINGS, Map.of("input", settingsInput));
        Map<String, Object> expectedIncidentSettings =
                Map.of("createIncident", true, "severity", "HIGH", "createTicket", false);

        // execution
        ExecutionResult turnedOn = queryExecutor.execute(TURN_ON_FOR_ALL);

        // verifications
        assertThat(saved.getErrors()).isEmpty();
        assertThat(policy(saved, "updateOsUpdateSettings"))
                .containsEntry("incidentDefaults", expectedIncidentSettings);
        assertThat(turnedOn.getErrors()).isEmpty();
        assertThat(turnedOn.<Map<String, List<Map<String, Object>>>>getData().get("turnOnOsUpdatePolicies"))
                .singleElement()
                .satisfies(policy -> assertThat(policy)
                        .containsEntry("name", "Workstations")
                        .containsEntry("machineIds", List.of(FIRST_MACHINE_ID))
                        .containsEntry("incidentSettings", expectedIncidentSettings));
    }

    @Test
    void turnOnForAll_deviceWhoseAgentCannotInstallOsUpdates_leftOutWithItsReasonAndNotPlaced() {
        // setup
        mongoTemplate.getCollection(OS_STATES).updateMany(
                Filters.in("machineId", FIRST_MACHINE_ID, SECOND_MACHINE_ID),
                new Document("$set", new Document("osProductType", "WORKSTATION")));
        agentCannotInstallOsUpdates(SECOND_MACHINE_ID);

        // execution
        ExecutionResult preview = queryExecutor.execute(TURN_ON_PREVIEW);
        ExecutionResult turnedOn = queryExecutor.execute(TURN_ON_FOR_ALL);

        // verifications
        assertThat(preview.getErrors()).isEmpty();
        assertThat(policy(preview, "osUpdatePolicyTurnOnPreview"))
                .extractingByKey("notManageableDevices", InstanceOfAssertFactories.list(Map.class))
                .contains(Map.of("machineId", SECOND_MACHINE_ID, "reasons", List.of("AGENT_CANNOT_INSTALL")));
        assertThat(turnedOn.getErrors()).isEmpty();
        assertThat(turnedOn.<Map<String, List<Map<String, Object>>>>getData().get("turnOnOsUpdatePolicies"))
                .singleElement()
                .satisfies(policy -> assertThat(policy).containsEntry("machineIds", List.of(FIRST_MACHINE_ID)));
    }

    @Test
    void policyNamingADeviceWhoseAgentCannotInstallOsUpdates_refusedNamingIt() {
        // setup
        agentCannotInstallOsUpdates(SECOND_MACHINE_ID);

        // execution
        ExecutionResult created = queryExecutor.execute(CREATE, Map.of("input", input("Servers", SECOND_MACHINE_ID)));

        // verifications
        assertError(created, "VALIDATION_ERROR", "machineIds names devices a policy cannot take: " + SECOND_MACHINE_ID);
        assertThat(mongoTemplate.getCollection(POLICIES).countDocuments()).isZero();
    }

    @Test
    void incidentDefaultsSavedWithoutTheSwitch_switchTurnedOffMeanwhileKept() {
        // setup
        queryExecutor.execute(SAVE_SETTINGS, Map.of("input", Map.of("addNewDevicesAutomatically", false)));
        Map<String, Object> settingsInput = Map.of("incidentDefaults", Map.of("createIncident", true, "severity", "HIGH"));

        // execution
        ExecutionResult saved = queryExecutor.execute(SAVE_SETTINGS, Map.of("input", settingsInput));

        // verifications
        assertThat(saved.getErrors()).isEmpty();
        assertThat(policy(saved, "updateOsUpdateSettings"))
                .containsEntry("addNewDevicesAutomatically", false)
                .containsEntry("incidentDefaults", Map.of("createIncident", true, "severity", "HIGH", "createTicket", false));
    }

    @Test
    void incidentDefaultsWithATicketWithoutAnIncident_refusedNamingTheField() {
        // setup
        Map<String, Object> settingsInput = Map.of("addNewDevicesAutomatically", true,
                "incidentDefaults", Map.of("createTicket", true));

        // execution
        ExecutionResult refused = queryExecutor.execute(SAVE_SETTINGS, Map.of("input", settingsInput));

        // verifications
        assertThat(refused.getErrors()).singleElement()
                .satisfies(error -> assertThat(error.getMessage()).contains("incidentDefaults.createTicket"));
        assertThat(mongoTemplate.getCollection(SETTINGS).countDocuments()).isZero();
    }

    @Test
    void policyWhoseLastDeviceWasRemoved_turnedOffWithNoDevice() {
        // setup
        Map<String, Object> serversPolicy = create(input("Servers", FIRST_MACHINE_ID));
        Object id = serversPolicy.get("id");
        queryExecutor.execute(REMOVE_DEVICES, Map.of("id", id, "machineIds", List.of(FIRST_MACHINE_ID)));
        Map<String, Object> input = Map.of("name", "Servers", "enabled", false, "machineIds", List.of());

        // execution
        ExecutionResult updated = queryExecutor.execute(UPDATE, Map.of("id", id, "input", input));

        // verifications
        assertThat(updated.getErrors()).isEmpty();
        assertThat(policy(updated, "updateOsUpdatePolicy"))
                .containsEntry("enabled", false)
                .containsEntry("machineIds", List.of())
                .containsEntry("deviceCount", 0);
    }

    @Test
    void policyUpdatedWithoutMachineIds_keepsItsDevicesAndTheOneThatJoinedItMeanwhile() {
        // setup
        Map<String, Object> serversPolicy = create(input("Servers", FIRST_MACHINE_ID));
        Object id = serversPolicy.get("id");
        queryExecutor.execute(ADD_DEVICES, Map.of("id", id, "machineIds", List.of(SECOND_MACHINE_ID)));
        Map<String, Object> input = Map.of("name", "Servers renamed");

        // execution
        ExecutionResult updated = queryExecutor.execute(UPDATE, Map.of("id", id, "input", input));

        // verifications
        assertThat(updated.getErrors()).isEmpty();
        assertThat(policy(updated, "updateOsUpdatePolicy"))
                .containsEntry("name", "Servers renamed")
                .containsEntry("machineIds", List.of(FIRST_MACHINE_ID, SECOND_MACHINE_ID));
    }

    @Test
    void assignableDevices_filterOfAnOrganization_itsAssignableDevicesOnly() {
        // setup
        moveToOrganization("org-1", SECOND_MACHINE_ID, MAC_MACHINE_ID);
        DeviceFilterCriteria deviceFilterCriteria = DeviceFilterCriteria.builder().organizationIds(List.of("org-1")).build();
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(50).build();

        // execution
        CountedGenericQueryResult<Machine> assignableDevices = osUpdatePolicyService.queryAssignableDevices(
                NO_POLICY_ONLY, deviceFilterCriteria, cursorPaginationCriteria, OWN_MACHINES, null);

        // verifications
        assertThat(assignableDevices.getItems()).extracting(Machine::getMachineId).containsExactly(SECOND_MACHINE_ID);
        assertThat(assignableDevices.getFilteredCount()).isEqualTo(1);
    }

    @Test
    void assignableDeviceFilters_policyNamingOneDevice_countsTheDevicesNoPolicyNamesUnderTheFilterAndSearch() {
        // setup
        create(input("Servers", FIRST_MACHINE_ID));
        moveToOrganization("org-1", SECOND_MACHINE_ID, MAC_MACHINE_ID);
        DeviceFilterCriteria deviceFilterCriteria = DeviceFilterCriteria.builder().organizationIds(List.of("org-1")).build();

        // execution
        DeviceFilters everyAssignableDevice = osUpdatePolicyService.getAssignableDeviceFilters(NO_POLICY_ONLY, null, OWN_MACHINES);
        DeviceFilters ofTheOrganization =
                osUpdatePolicyService.getAssignableDeviceFilters(NO_POLICY_ONLY, deviceFilterCriteria, OWN_MACHINES);

        // verifications
        assertThat(everyAssignableDevice.getFilteredCount()).isEqualTo(2);
        assertThat(ofTheOrganization.getFilteredCount()).isEqualTo(1);
    }

    @Test
    void assignableDevices_manageableWindowsDevicesOfTheTenantThatNoPolicyNames() {
        // setup
        saveOldShapePolicy();
        create(input("Servers", FIRST_MACHINE_ID));
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(50).build();

        // execution
        CountedGenericQueryResult<Machine> assignableDevices =
                osUpdatePolicyService.queryAssignableDevices(NO_POLICY_ONLY, null, cursorPaginationCriteria, OWN_MACHINES, null);

        // verifications
        assertThat(assignableDevices.getItems()).extracting(Machine::getMachineId)
                .containsExactlyInAnyOrder(SECOND_MACHINE_ID, THIRD_MACHINE_ID);
        assertThat(assignableDevices.getFilteredCount()).isEqualTo(2);
    }

    @Test
    void deviceOfAnotherPolicy_offeredToThePolicyAskedForAndMovedToIt() {
        // setup
        Object serversId = create(input("Servers", FIRST_MACHINE_ID, SECOND_MACHINE_ID)).get("id");
        Object laptopsId = create(input("Laptops", THIRD_MACHINE_ID)).get("id");
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(50).build();
        OsUpdatePolicyAssignableDevicesScope laptopsScope = OsUpdatePolicyAssignableDevicesScope.builder()
                .withDevicesOfOtherPolicies(true)
                .osUpdatePolicyId((String) laptopsId)
                .build();

        // execution
        CountedGenericQueryResult<Machine> offered = osUpdatePolicyService.queryAssignableDevices(
                laptopsScope, null, cursorPaginationCriteria, OWN_MACHINES, null);
        ExecutionResult refused = queryExecutor.execute(
                ADD_DEVICES, Map.of("id", laptopsId, "machineIds", List.of(FIRST_MACHINE_ID)));
        ExecutionResult moved = queryExecutor.execute(
                MOVE_DEVICES, Map.of("id", laptopsId, "machineIds", List.of(FIRST_MACHINE_ID)));

        // verifications
        assertThat(offered.getItems()).extracting(Machine::getMachineId)
                .containsExactlyInAnyOrder(FIRST_MACHINE_ID, SECOND_MACHINE_ID);
        assertThat(refused.getErrors()).hasSize(1);
        assertThat(moved.getErrors()).isEmpty();
        assertThat(policy(moved, "addDevicesToOsUpdatePolicy"))
                .containsEntry("machineIds", List.of(FIRST_MACHINE_ID, THIRD_MACHINE_ID));
        ExecutionResult servers = queryExecutor.execute(READ, Map.of("id", serversId));
        assertThat(policy(servers, "osUpdatePolicy")).containsEntry("machineIds", List.of(SECOND_MACHINE_ID));
        Map<String, OsUpdatePolicyResponse> policyByMachineId =
                osUpdatePolicyService.findPoliciesOfDevices(List.of(FIRST_MACHINE_ID, SECOND_MACHINE_ID, MAC_MACHINE_ID));
        assertThat(policyByMachineId).containsOnlyKeys(FIRST_MACHINE_ID, SECOND_MACHINE_ID);
        assertThat(policyByMachineId.get(FIRST_MACHINE_ID).getName()).isEqualTo("Laptops");
        assertThat(policyByMachineId.get(SECOND_MACHINE_ID).getName()).isEqualTo("Servers");
    }

    @Test
    void assignableDevices_noPolicyStored_everyManageableWindowsDeviceOfTheTenant() {
        // setup
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(50).build();

        // execution
        CountedGenericQueryResult<Machine> assignableDevices =
                osUpdatePolicyService.queryAssignableDevices(NO_POLICY_ONLY, null, cursorPaginationCriteria, OWN_MACHINES, null);

        // verifications
        assertThat(assignableDevices.getItems()).extracting(Machine::getMachineId)
                .containsExactlyInAnyOrder(FIRST_MACHINE_ID, SECOND_MACHINE_ID, THIRD_MACHINE_ID);
    }

    @Test
    void assignableDevices_deviceWhoseAgentCannotInstallOsUpdates_notAmongThem() {
        // setup
        agentCannotInstallOsUpdates(SECOND_MACHINE_ID);
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(50).build();

        // execution
        CountedGenericQueryResult<Machine> assignableDevices =
                osUpdatePolicyService.queryAssignableDevices(NO_POLICY_ONLY, null, cursorPaginationCriteria, OWN_MACHINES, null);

        // verifications
        assertThat(assignableDevices.getItems()).extracting(Machine::getMachineId)
                .containsExactlyInAnyOrder(FIRST_MACHINE_ID, THIRD_MACHINE_ID);
    }

    @Test
    void assignableDevices_searchThatMatchesOneDevice_thatDeviceOnly() {
        // setup
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(50).build();

        // execution
        CountedGenericQueryResult<Machine> assignableDevices =
                osUpdatePolicyService.queryAssignableDevices(NO_POLICY_ONLY, null, cursorPaginationCriteria, THIRD_MACHINE_ID, null);

        // verifications
        assertThat(assignableDevices.getItems()).extracting(Machine::getMachineId).containsExactly(THIRD_MACHINE_ID);
        assertThat(assignableDevices.getFilteredCount()).isEqualTo(1);
    }

    @Test
    void assignableDevices_askedPageByPage_everyDeviceOnceAndTheLastPageEndsTheList() {
        // setup
        CursorPaginationCriteria firstPageCriteria = CursorPaginationCriteria.builder().limit(2).build();

        // execution
        CountedGenericQueryResult<Machine> firstPage =
                osUpdatePolicyService.queryAssignableDevices(NO_POLICY_ONLY, null, firstPageCriteria, OWN_MACHINES, null);
        ConnectionArgs secondPageArgs = ConnectionArgs.builder()
                .first(2).after(firstPage.getPageInfo().getEndCursor())
                .build();
        CursorPaginationCriteria secondPageCriteria = CursorPaginationCriteria.fromConnectionArgs(secondPageArgs);
        CountedGenericQueryResult<Machine> secondPage =
                osUpdatePolicyService.queryAssignableDevices(NO_POLICY_ONLY, null, secondPageCriteria, OWN_MACHINES, null);

        // verifications
        assertThat(firstPage.getItems()).hasSize(2);
        assertThat(firstPage.getPageInfo().isHasNextPage()).isTrue();
        assertThat(firstPage.getFilteredCount()).isEqualTo(3);
        assertThat(secondPage.getItems()).hasSize(1);
        assertThat(secondPage.getPageInfo().isHasNextPage()).isFalse();
        List<String> pagedMachineIds = new ArrayList<>();
        firstPage.getItems().forEach(machine -> pagedMachineIds.add(machine.getMachineId()));
        secondPage.getItems().forEach(machine -> pagedMachineIds.add(machine.getMachineId()));
        assertThat(pagedMachineIds)
                .containsExactlyInAnyOrder(FIRST_MACHINE_ID, SECOND_MACHINE_ID, THIRD_MACHINE_ID);
    }

    @Test
    void assignableDevices_noDeviceCanBeAssigned_emptyList() {
        // setup
        mongoTemplate.getCollection(OS_STATES).deleteMany(Filters.regex("machineId", "^" + OWN_MACHINES));
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(50).build();

        // execution
        CountedGenericQueryResult<Machine> assignableDevices =
                osUpdatePolicyService.queryAssignableDevices(NO_POLICY_ONLY, null, cursorPaginationCriteria, OWN_MACHINES, null);

        // verifications
        assertThat(assignableDevices.getItems()).isEmpty();
        assertThat(assignableDevices.getFilteredCount()).isZero();
    }

    @Test
    void deviceCounts_policiesOnAndOff_eachWindowsDeviceThatReportedCountedOnceAndTheCountsAddUp() {
        // setup
        removeTheOsStatesOfOtherTests();
        Map<String, Object> enabledInput = new HashMap<>(input("On", FIRST_MACHINE_ID));
        enabledInput.put("enabled", true);
        create(enabledInput);
        create(input("Off", SECOND_MACHINE_ID));
        saveOldShapePolicy();
        CursorPaginationCriteria cursorPaginationCriteria = CursorPaginationCriteria.builder().limit(50).build();
        CountedGenericQueryResult<Machine> assignableDevices =
                osUpdatePolicyService.queryAssignableDevices(NO_POLICY_ONLY, null, cursorPaginationCriteria, OWN_MACHINES, null);

        // execution
        Map<String, Object> deviceCounts = deviceCounts(null);

        // verifications
        assertThat(deviceCounts).containsExactlyInAnyOrderEntriesOf(Map.of(
                "deviceCount", 4,
                "enabledPolicyDeviceCount", 1,
                "enabledPolicyCount", 1,
                "disabledPolicyDeviceCount", 1,
                "noPolicyDeviceCount", 1,
                "notManageableDeviceCount", 1));
        assertThat(assignableDevices.getFilteredCount()).isEqualTo(deviceCounts.get("noPolicyDeviceCount"));
    }

    @Test
    void deviceCounts_organizations_onlyTheirDevicesAndThePoliciesThatNameThem() {
        // setup
        removeTheOsStatesOfOtherTests();
        moveToOrganization("org-a", FIRST_MACHINE_ID, SECOND_MACHINE_ID);
        moveToOrganization("org-b", THIRD_MACHINE_ID, NOT_MANAGEABLE_MACHINE_ID, MAC_MACHINE_ID);
        Map<String, Object> firstEnabledInput = new HashMap<>(input("On A", FIRST_MACHINE_ID));
        firstEnabledInput.put("enabled", true);
        create(firstEnabledInput);
        Map<String, Object> secondEnabledInput = new HashMap<>(input("On B", THIRD_MACHINE_ID));
        secondEnabledInput.put("enabled", true);
        create(secondEnabledInput);

        // execution
        Map<String, Object> orgA = deviceCounts(List.of("org-a"));
        Map<String, Object> orgB = deviceCounts(List.of("org-b"));
        Map<String, Object> both = deviceCounts(List.of("org-a", "org-b"));
        Map<String, Object> everyOrganization = deviceCounts(List.of());
        Map<String, Object> withoutDevices = deviceCounts(List.of("org-without-devices"));

        // verifications
        assertThat(orgA).containsExactlyInAnyOrderEntriesOf(Map.of(
                "deviceCount", 2, "enabledPolicyDeviceCount", 1, "enabledPolicyCount", 1,
                "disabledPolicyDeviceCount", 0, "noPolicyDeviceCount", 1, "notManageableDeviceCount", 0));
        assertThat(orgB).containsExactlyInAnyOrderEntriesOf(Map.of(
                "deviceCount", 2, "enabledPolicyDeviceCount", 1, "enabledPolicyCount", 1,
                "disabledPolicyDeviceCount", 0, "noPolicyDeviceCount", 0, "notManageableDeviceCount", 1));
        Map<String, Object> expectedOfBoth = Map.of(
                "deviceCount", 4, "enabledPolicyDeviceCount", 2, "enabledPolicyCount", 2,
                "disabledPolicyDeviceCount", 0, "noPolicyDeviceCount", 1, "notManageableDeviceCount", 1);
        assertThat(both).containsExactlyInAnyOrderEntriesOf(expectedOfBoth);
        assertThat(everyOrganization).containsExactlyInAnyOrderEntriesOf(expectedOfBoth);
        assertThat(withoutDevices.values()).containsOnly(0);
    }

    @Test
    void deviceCounts_deviceOfAPolicyThatIsNotManageableSince_stillCountedWithItsPolicy() {
        // setup
        removeTheOsStatesOfOtherTests();
        Map<String, Object> enabledInput = new HashMap<>(input("On", FIRST_MACHINE_ID));
        enabledInput.put("enabled", true);
        create(enabledInput);
        mongoTemplate.getCollection(OS_STATES).updateOne(Filters.eq("machineId", FIRST_MACHINE_ID),
                new Document("$set", new Document("manageability.state", "NOT_MANAGEABLE")));

        // execution
        Map<String, Object> deviceCounts = deviceCounts(null);

        // verifications
        assertThat(deviceCounts).containsExactlyInAnyOrderEntriesOf(Map.of(
                "deviceCount", 4, "enabledPolicyDeviceCount", 1, "enabledPolicyCount", 1,
                "disabledPolicyDeviceCount", 0, "noPolicyDeviceCount", 2, "notManageableDeviceCount", 1));
    }

    // WARNING: the mock of the harness answers null, which the mutations read as "Add All Devices not asked for".
    private void mapAllAssignableDevicesAsTheRealMapperDoes() {
        GraphQLDeviceMapper realGraphQLDeviceMapper = new GraphQLDeviceMapper();
        Mockito.when(graphQLDeviceMapper.toOsUpdatePolicyAllAssignableDevicesCriteria(Mockito.any()))
                .thenAnswer(invocation -> {
                    OsUpdatePolicyAllAssignableDevicesInput allAssignableDevices = invocation.getArgument(0);
                    return realGraphQLDeviceMapper.toOsUpdatePolicyAllAssignableDevicesCriteria(allAssignableDevices);
                });
    }

    private Map<String, Object> deviceCounts(List<String> organizationIds) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("organizationIds", organizationIds);
        ExecutionResult counted = queryExecutor.execute(DEVICE_COUNTS, variables);
        assertThat(counted.getErrors()).isEmpty();
        return counted.<Map<String, Map<String, Object>>>getData().get("osUpdatePolicyDeviceCounts");
    }

    // WARNING: the counts are tenant wide, and the other test classes of the module leave their devices in the
    // same database.
    private void removeTheOsStatesOfOtherTests() {
        mongoTemplate.getCollection(OS_STATES)
                .deleteMany(Filters.not(Filters.regex("machineId", "^" + OWN_MACHINES)));
    }

    private void moveToOrganization(String organizationId, String... machineIds) {
        Document inOrganization = new Document("$set", new Document("organizationId", organizationId));
        mongoTemplate.getCollection(MACHINES).updateMany(Filters.in("machineId", machineIds), inOrganization);
        mongoTemplate.getCollection(OS_STATES).updateMany(Filters.in("machineId", machineIds), inOrganization);
    }

    private Map<String, Object> create(Map<String, Object> input) {
        ExecutionResult created = queryExecutor.execute(CREATE, Map.of("input", input));
        assertThat(created.getErrors()).isEmpty();
        return policy(created, "createOsUpdatePolicy");
    }

    private void saveMachine(String machineId, String tenantId, String osType, String status) {
        Document machine = new Document("machineId", machineId)
                .append("tenantId", tenantId)
                .append("status", status)
                .append("hostname", "host-" + machineId)
                .append("osType", osType);
        mongoTemplate.getCollection(MACHINES).insertOne(machine);
    }

    private void saveOsState(String machineId, String tenantId, String platform, String manageabilityState) {
        Document osState = new Document("machineId", machineId)
                .append("tenantId", tenantId)
                .append("version", 0L)
                .append("platform", platform)
                .append("manageability", new Document("state", manageabilityState))
                .append("osUpdateInstall", true);
        mongoTemplate.getCollection(OS_STATES).insertOne(osState);
    }

    // As the report of an agent from before it could install OS updates: it sends no osUpdateInstall.
    private void agentCannotInstallOsUpdates(String machineId) {
        mongoTemplate.getCollection(OS_STATES).updateOne(Filters.eq("machineId", machineId),
                new Document("$unset", new Document("osUpdateInstall", "")));
    }

    // The policy as it was stored before the device list moved to the top level.
    private void saveOldShapePolicy() {
        Document target = new Document("type", "DEVICE").append("machineIds", List.of(SECOND_MACHINE_ID));
        Document oldShapePolicy = new Document("tenantId", TENANT_ID).append("name", "Old shape").append("target", target);
        mongoTemplate.getCollection(POLICIES).insertOne(oldShapePolicy);
    }

    private static Map<String, Object> input(String name, String... machineIds) {
        return Map.of("name", name, "machineIds", List.of(machineIds));
    }

    private static Map<String, Object> policy(ExecutionResult result, String field) {
        return result.<Map<String, Map<String, Object>>>getData().get(field);
    }

    private static void assertError(ExecutionResult result, String code, String... messageParts) {
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getExtensions()).containsEntry("code", code);
            assertThat(error.getMessage()).contains(messageParts);
        });
    }
}
