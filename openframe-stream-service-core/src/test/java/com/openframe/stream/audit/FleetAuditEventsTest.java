package com.openframe.stream.audit;

import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.model.redis.CachedMachineInfo;
import com.openframe.data.repository.redis.MachineIdCacheService;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static com.openframe.data.document.audit.AuditAction.FLEET_ACTIVITY_OTHER;
import static com.openframe.data.document.audit.AuditAction.FLEET_HOST_SECRET_VIEW;
import static com.openframe.data.document.audit.AuditAction.FLEET_POLICY_UPDATE;
import static com.openframe.data.document.audit.AuditOriginTool.FLEET;
import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.document.audit.AuditTargetType.DEVICE;
import static com.openframe.data.document.audit.AuditTargetType.TENANT;
import static com.openframe.data.document.tool.ToolType.FLEET_MDM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetAuditEventsTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1523";
    private static final String OPENFRAME_ACCOUNT_EMAIL = "admin@openframe.local";
    private static final AuditActor JANE =
            AuditActor.toolAccount("42", "Jane Miller", "jane.miller@example.com");
    private static final IntegratedToolEnrichedData NO_DEVICE =
            IntegratedToolEnrichedData.builder().tenantId(TENANT_ID).build();
    private static final IntegratedToolEnrichedData WITH_DEVICE =
            IntegratedToolEnrichedData.builder().tenantId(TENANT_ID).machineId(MACHINE_ID).build();

    @Mock
    private MachineIdCacheService machineIdCacheService;

    private final ObjectMapper objectMapper = new JsonMapper();
    private FleetAuditEvents fleetAuditEvents;

    @BeforeEach
    void setUp() {
        fleetAuditEvents = new FleetAuditEvents(objectMapper, machineIdCacheService, OPENFRAME_ACCOUNT_EMAIL);
    }

    @Test
    void eventsOf_rowOfOpenFrameAccount_givesNoEvent() {
        // setup
        ObjectNode row = editedPolicyRow().put("user_email", OPENFRAME_ACCOUNT_EMAIL);

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("edited_policy", row), NO_DEVICE);

        // verifications
        assertThat(events).isEmpty();
    }

    @Test
    void eventsOf_rowOfAnotherAccount_isByThatToolAccount() {
        // setup
        ObjectNode row = editedPolicyRow();

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("edited_policy", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor)
                .containsExactly(JANE);
    }

    @Test
    void eventsOf_editedPolicy_isAFleetEventOfTheTenantAtTheToolsTime() {
        // setup
        ObjectNode row = editedPolicyRow();
        Instant toolTime = Instant.parse("2026-12-21T10:09:30.512Z");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("edited_policy", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getId, AuditEntry::getTenantId, AuditEntry::getOriginTool,
                        AuditEntry::getOccurredAt, AuditEntry::getAction, AuditEntry::getTargetId,
                        AuditEntry::getTargetName)
                .containsExactly(tuple("activity-1", TENANT_ID, FLEET, toolTime, FLEET_POLICY_UPDATE, "938",
                        "Firewall on"));
    }

    @Test
    void eventsOf_rowWithoutUser_isBySystemFleet() {
        // setup
        ObjectNode row = rowWithoutUser("""
                {"host_id":1523,"host_serial":"F902C3867A9E4D56","host_display_name":"DESKTOP-R01TCN0"}""");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("fleet_enrolled", row), WITH_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor).containsExactly(AuditActor.system("Fleet"));
    }

    @Test
    void eventsOf_fleetInitiatedRowWithUser_isBySystemFleet() {
        // setup
        ObjectNode row = rowOfJane("""
                {"host_id":1523,"script_name":"collect-logs.ps1"}""").put("fleet_initiated", 1);

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("ran_script", row), WITH_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor).containsExactly(AuditActor.system("Fleet"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            installed_software                  | {"host_id":1523,"self_service":true,"software_title":"Slack"}
            installed_all_self_service_software | {"host_id":1523,"software_titles_count":4}
            """)
    void eventsOf_selfServiceInstallOnKnownDevice_isByTheDevicesEndUser(String type, String details) {
        // setup
        DeserializedDebeziumMessage message = message(type, rowWithoutUser(details));

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message, WITH_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor)
                .containsExactly(AuditActor.endUser(MACHINE_ID, List.of(), TENANT_ID));
    }

    @Test
    void eventsOf_selfServiceInstallOnUnknownDevice_isBySystemFleet() {
        // setup
        when(machineIdCacheService.getMachine(TENANT_ID, FLEET_MDM, "1523")).thenReturn(null);
        ObjectNode row = rowWithoutUser("""
                {"host_id":1523,"self_service":true,"software_title":"Slack"}""");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("installed_software", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor).containsExactly(AuditActor.system("Fleet"));
    }

    @Test
    void eventsOf_failedSignIn_isRefusedForInvalidCredentials() {
        // setup
        DeserializedDebeziumMessage message = failedSignIn();

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message, NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(tuple(REFUSED, "INVALID_CREDENTIALS"));
    }

    @Test
    void eventsOf_failedSignIn_isByTheTypedEmail() {
        // setup
        DeserializedDebeziumMessage message = failedSignIn();
        String email = "oleg.petrenko@example.com";

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message, NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor)
                .containsExactly(AuditActor.toolAccount(null, email, email));
    }

    @Test
    void eventsOf_failedSignIn_targetsTheTypedEmail() {
        // setup
        DeserializedDebeziumMessage message = failedSignIn();

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message, NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry).extracting(AuditEntry::getTargetName)
                .containsExactly("oleg.petrenko@example.com");
    }

    @Test
    void eventsOf_accountDeletedByAnotherAccount_targetsTheDeletedAccount() {
        // setup
        ObjectNode row = rowOfJane("""
                {"user_id":77,"user_name":"Oleg Petrenko","user_email":"oleg.petrenko@example.com"}""");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("deleted_user", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getTargetId, AuditEntry::getTargetName)
                .containsExactly(tuple("77", "Oleg Petrenko"));
    }

    @Test
    void eventsOf_signIn_targetsTheSignedInAccount() {
        // setup
        ObjectNode row = rowOfJane("""
                {"public_ip":"203.0.113.24"}""");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("user_logged_in", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getTargetId, AuditEntry::getTargetName)
                .containsExactly(tuple("42", "Jane Miller"));
    }

    @Test
    void eventsOf_typeStartingWithFailed_isFailure() {
        // setup
        ObjectNode row = rowWithoutUser("""
                {"host_id":1523,"host_platform":"windows","exit_code":5}""");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("failed_lock", row), WITH_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry).extracting(AuditEntry::getOutcome)
                .containsExactly(FAILURE);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            installed_app_store_app | {"status":"failed_install","failure_reason":"No IdP username"} | No IdP username
            installed_certificate   | {"status":"failed_install","detail":"SCEP was rejected"}       | SCEP was rejected
            failed_lock             | {"host_id":1523,"exit_code":5}                                 | Exit code 5
            failed_lock             | {"host_id":1523,"detail":"MCMDMErrorDomain (12021)"}           | MCMDMErrorDomain (12021)
            failed_unlock           | {"host_id":1523,"exit_code":1}                                 | Exit code 1
            """)
    void eventsOf_failedRow_isFailureWithFleetsReason(String type, String details, String reason) {
        // setup
        DeserializedDebeziumMessage message = message(type, rowOfJane(details));

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message, WITH_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(tuple(FAILURE, reason));
    }

    @ParameterizedTest
    @ValueSource(strings = {"read_host_disk_encryption_key", "read_host_unlock_pin"})
    void eventsOf_deviceSecretRead_isASecretView(String type) {
        // setup
        DeserializedDebeziumMessage message = message(type, rowOfJane("{\"host_id\":1523}"));

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message, WITH_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry).extracting(AuditEntry::getAction)
                .containsExactly(FLEET_HOST_SECRET_VIEW);
    }

    @Test
    void eventsOf_installedStatus_isSuccess() {
        // setup
        ObjectNode row = rowOfJane("""
                {"status":"installed","host_id":1523,"software_title":"Slack"}""");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("installed_software", row), WITH_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry).extracting(AuditEntry::getOutcome)
                .containsExactly(SUCCESS);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            applied_spec_policy      | {"policies":[{"name":"Uptime","critical":true},{"name":"Disk","critical":false}]}
            applied_spec_saved_query | {"specs":[{"name":"Uptime","critical":true},{"name":"Disk","critical":false}]}
            """)
    void eventsOf_specOfTwoItems_givesOneEventPerItemByTheAccount(String type, String details) {
        // setup
        DeserializedDebeziumMessage message = message(type, rowOfJane(details));
        Map<String, Object> firstDetails = Map.of(
                "toolEventType", type,
                "critical", true);
        Map<String, Object> secondDetails = Map.of(
                "toolEventType", type,
                "critical", false);

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message, NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getId, AuditEntry::getTargetName, AuditEntry::getDetails)
                .containsExactly(
                        tuple("activity-1-0", "Uptime", firstDetails),
                        tuple("activity-1-1", "Disk", secondDetails));
        assertThat(events).extracting(ToolAuditEvent::actor).containsOnly(JANE);
    }

    @Test
    void eventsOf_twoDeletedQueries_givesOneEventPerQueryByTheAccount() {
        // setup
        ObjectNode row = rowOfJane("""
                {"team_id":57,"query_ids":[186,187]}""");
        Map<String, Object> details = Map.of(
                "toolEventType", "deleted_multiple_saved_query",
                "team_id", 57L);

        // execution
        List<ToolAuditEvent> events =
                fleetAuditEvents.eventsOf(message("deleted_multiple_saved_query", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getId, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(
                        tuple("activity-1-0", "186", details),
                        tuple("activity-1-1", "187", details));
        assertThat(events).extracting(ToolAuditEvent::actor).containsOnly(JANE);
    }

    @Test
    void eventsOf_twoTransferredHosts_givesOneEventPerHostByTheAccount() {
        // setup
        when(machineIdCacheService.getMachine(TENANT_ID, FLEET_MDM, "1523")).thenReturn(machine(MACHINE_ID));
        when(machineIdCacheService.getMachine(TENANT_ID, FLEET_MDM, "1601")).thenReturn(machine("machine-1601"));
        ObjectNode row = rowOfJane("""
                {"team_id":604,"host_ids":[1523,1601],"host_display_names":["DESKTOP-R01TCN0","MacBook Pro"]}""");
        Map<String, Object> firstDetails = Map.of(
                "toolEventType", "transferred_hosts",
                "team_id", 604L,
                "host_id", 1523L,
                "host_display_name", "DESKTOP-R01TCN0");
        Map<String, Object> secondDetails = Map.of(
                "toolEventType", "transferred_hosts",
                "team_id", 604L,
                "host_id", 1601L,
                "host_display_name", "MacBook Pro");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("transferred_hosts", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getId, AuditEntry::getDeviceId, AuditEntry::getTargetId, AuditEntry::getDetails)
                .containsExactly(
                        tuple("activity-1-0", MACHINE_ID, MACHINE_ID, firstDetails),
                        tuple("activity-1-1", "machine-1601", "machine-1601", secondDetails));
        assertThat(events).extracting(ToolAuditEvent::actor).containsOnly(JANE);
    }

    @Test
    void eventsOf_transferredHostWithoutMachine_keepsTheHostName() {
        // setup
        when(machineIdCacheService.getMachine(TENANT_ID, FLEET_MDM, "1523")).thenReturn(null);
        ObjectNode row = rowOfJane("""
                {"team_id":604,"host_ids":[1523],"host_display_names":["DESKTOP-R01TCN0"]}""");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("transferred_hosts", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry).extracting(AuditEntry::getTargetName)
                .containsExactly("DESKTOP-R01TCN0");
    }

    @Test
    void eventsOf_unknownType_isOtherActivityWithItsRawTypeAndDetails() {
        // setup
        ObjectNode row = rowOfUnknownType();
        Map<String, Object> details = Map.of(
                "toolEventType", "added_dashboard_widget",
                "widget_name", "Overview");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("added_dashboard_widget", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getAction, AuditEntry::getDetails)
                .containsExactly(tuple(FLEET_ACTIVITY_OTHER, details));
    }

    @Test
    void eventsOf_otherActivityWithoutHost_targetsTheTenant() {
        // setup
        ObjectNode row = rowOfUnknownType();

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("added_dashboard_widget", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getTargetType, AuditEntry::getTargetId)
                .containsExactly(tuple(TENANT, TENANT_ID));
    }

    @Test
    void eventsOf_otherActivityOnHostWithoutMachine_targetsTheDeviceByHostName() {
        // setup
        when(machineIdCacheService.getMachine(TENANT_ID, FLEET_MDM, "1702")).thenReturn(null);
        ObjectNode row = rowOfJane("""
                {"host_id":1702,"host_display_name":"Pixel 9","certificate_name":"wifi-client"}""");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("resent_certificate", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getTargetType, AuditEntry::getTargetName)
                .containsExactly(tuple(DEVICE, "Pixel 9"));
    }

    @Test
    void eventsOf_enrichmentWithoutMachine_findsTheDeviceByHostIdOfTheDetails() {
        // setup
        when(machineIdCacheService.getMachine(TENANT_ID, FLEET_MDM, "1523")).thenReturn(machine(MACHINE_ID));
        ObjectNode row = rowOfJane("""
                {"host_id":1523,"host_display_name":"DESKTOP-R01TCN0"}""");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("locked_host", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getDeviceId, AuditEntry::getTargetId)
                .containsExactly(tuple(MACHINE_ID, MACHINE_ID));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            installed_software                 | {"software_title":"Slack"}      | FLEET_SOFTWARE | Slack
            uninstalled_software               | {"software_title":"Slack"}      | FLEET_SOFTWARE | Slack
            ran_script                         | {"script_name":"logs.ps1"}      | FLEET_SCRIPT   | logs.ps1
            ran_script_batch                   | {"script_name":"logs.ps1"}      | FLEET_SCRIPT   | logs.ps1
            resent_configuration_profile_batch | {"profile_name":"Wi-Fi"}        | FLEET_PROFILE  | Wi-Fi
            created_user                       | {"user_name":"Oleg Petrenko"}   | TOOL_ACCOUNT   | Oleg Petrenko
            user_failed_login                  | {"email":"oleg@example.com"}    | TOOL_ACCOUNT   | oleg@example.com
            """)
    void eventsOf_rowThatNamesItsTarget_keepsTheNameOnlyAsTheTarget(String type, String details,
                                                                   AuditTargetType targetType, String name) {
        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message(type, rowOfJane(details)), WITH_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getTargetType, AuditEntry::getTargetName, AuditEntry::getDeviceId,
                        AuditEntry::getDetails)
                .containsExactly(tuple(targetType, name, MACHINE_ID, Map.of("toolEventType", type)));
    }

    @Test
    void eventsOf_liveQuery_targetsTheTenant() {
        // setup
        ObjectNode row = rowOfJane("""
                {"targets_count":3}""");

        // execution
        List<ToolAuditEvent> events = fleetAuditEvents.eventsOf(message("live_query", row), NO_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getTargetType, AuditEntry::getTargetId)
                .containsExactly(tuple(TENANT, TENANT_ID));
    }

    @Test
    void eventsOf_allSelfServiceSoftwareInstalled_targetsTheDevice() {
        // setup
        ObjectNode row = rowWithoutUser("""
                {"host_id":1523,"software_titles_count":4}""");

        // execution
        List<ToolAuditEvent> events =
                fleetAuditEvents.eventsOf(message("installed_all_self_service_software", row), WITH_DEVICE);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getTargetType, AuditEntry::getTargetId)
                .containsExactly(tuple(DEVICE, MACHINE_ID));
    }

    private DeserializedDebeziumMessage failedSignIn() {
        ObjectNode row = rowWithoutUser("""
                {"email":"oleg.petrenko@example.com","public_ip":"203.0.113.24"}""");
        return message("user_failed_login", row);
    }

    private ObjectNode editedPolicyRow() {
        return rowOfJane("""
                {"policy_id":938,"policy_name":"Firewall on"}""");
    }

    private ObjectNode rowOfUnknownType() {
        return rowOfJane("""
                {"widget_name":"Overview"}""");
    }

    private ObjectNode rowOfJane(String details) {
        return objectMapper.createObjectNode()
                .put("user_id", 42)
                .put("user_name", "Jane Miller")
                .put("user_email", "jane.miller@example.com")
                .put("fleet_initiated", 0)
                .put("details", details);
    }

    private ObjectNode rowWithoutUser(String details) {
        return objectMapper.createObjectNode()
                .putNull("user_id")
                .putNull("user_name")
                .put("user_email", "")
                .put("fleet_initiated", 0)
                .put("details", details);
    }

    private static DeserializedDebeziumMessage message(String type, ObjectNode row) {
        return DeserializedDebeziumMessage.builder()
                .toolEventId("activity-1")
                .sourceEventType(type)
                .eventTimestamp(1797847770512L)
                .debeziumMessage(row.toString())
                .build();
    }

    private static CachedMachineInfo machine(String machineId) {
        return new CachedMachineInfo(machineId, null, null, null);
    }
}
