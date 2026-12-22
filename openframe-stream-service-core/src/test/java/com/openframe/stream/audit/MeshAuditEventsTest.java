package com.openframe.stream.audit;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOriginTool;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.tool.ToolType;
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
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MeshAuditEventsTest {

    private static final String TENANT_ID = "01f5414a-79b3-438d-a721-93e69066ce38";
    private static final String MACHINE_ID = "6d925893-702a-4223-b62f-2f80b927cbaa";
    private static final String NODE_ID = "node/01f5414a-79b3-438d-a721-93e69066ce38/6HDBjv2hmF00ifGE";
    private static final String GROUP_ID = "mesh/01f5414a-79b3-438d-a721-93e69066ce38/FfnRE8d2RVnqkuo2";
    private static final String ADMIN_ID = "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io";
    private static final String ADMIN_NAME = "mesh@openframe.io";
    private static final String CHANGED_USER_ID = "user/01f5414a-79b3-438d-a721-93e69066ce38/anna.smith@example.com";
    private static final String RELAY_ID = "01MA4Q22BZHXJN1VTBCWPSZV5B.2.r3rd29tom2kh";
    private static final long EVENT_TIME = 1797602218788L;
    private static final String TECHNICIAN_ID = "0db676ed-33fa-46e8-a217-dd785d677e7b";
    private static final RemoteSessionAuditIds SESSION = new RemoteSessionAuditIds("01MA4Q22BZHXJN1VTBCWPSZV5B",
            "start-event-1", "root-event-1", TECHNICIAN_ID);
    private static final String SHARED_DESKTOP_STARTED = """
            {"msgid": 145,
             "msgArgs": ["01MA4Q22BZHXJN1VTBCWPSZV5B.2.r3rd29tom2kh"],
             "userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
             "username": "mesh@openframe.io"}
            """;
    private static final String TERMINAL_STARTED = """
            {"msgid": 14,
             "msgArgs": ["bxrmjy2lqysm", "213.110.156.119", "192.71.151.204"],
             "userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
             "username": "mesh@openframe.io"}
            """;
    private static final String RECORDING_FINISHED = """
            {"msgid": 146,
             "msgArgs": ["01MA4Q22BZHXJN1VTBCWPSZV5B.2.r3rd29tom2kh", 7],
             "name": "vm114267",
             "userids": ["user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io"]}
            """;
    private static final String USER_REMOVED_FROM_DEVICE_GROUP = """
            {"username": "mesh@openframe.io",
             "userid": "anna.smith@example.com",
             "meshid": "mesh/01f5414a-79b3-438d-a721-93e69066ce38/FfnRE8d2RVnqkuo2",
             "name": "OpenFrame",
             "msgid": 83,
             "msgArgs": ["anna.smith@example.com", "OpenFrame"]}
            """;

    @Mock
    private ObjectProvider<RemoteSessionLookup> sessionLookupProvider;
    @Mock
    private RemoteSessionLookup sessionLookup;
    @Mock
    private MachineIdCacheService machineIdCacheService;

    private MeshAuditEvents meshAuditEvents;

    @BeforeEach
    void setUp() {
        meshAuditEvents = new MeshAuditEvents(new JsonMapper(), sessionLookupProvider, machineIdCacheService);
    }

    @Test
    void eventsOf_deviceChangeWithoutUser_givesNoEvent() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.changenode", """
                {"msg": "Changed device WIN-3A3KP1QG4VP from group OpenFrame: os desc"}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).isEmpty();
    }

    @Test
    void eventsOf_deviceChangeByUser_isAMeshCentralEventOfTheTenantAtTheToolsTime() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.changenode", """
                {"userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
                 "msg": "Changed RDP credentials"}
                """);
        Instant toolTime = Instant.parse("2026-12-18T13:56:58.788Z");

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getId, AuditEntry::getTenantId, AuditEntry::getOriginTool,
                        AuditEntry::getOccurredAt, AuditEntry::getAction, AuditEntry::getDeviceId,
                        AuditEntry::getTargetId)
                .containsExactly(tuple("mesh-event-1", TENANT_ID, AuditOriginTool.MESHCENTRAL, toolTime,
                        AuditAction.MESH_DEVICE_UPDATE, MACHINE_ID, MACHINE_ID));
    }

    @Test
    void eventsOf_ignoredMessageIdOfARecordedType_givesNoEvent() {
        // setup
        DeserializedDebeziumMessage message = message("user.accountchange", """
                {"userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
                 "username": "mesh@openframe.io",
                 "msgid": 73,
                 "msg": "Device group notification changed"}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).isEmpty();
    }

    @Test
    void eventsOf_unknownMessageIdOnADevice_isOtherActionOfTheDevice() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.agentlog", """
                {"msgid": 165, "msg": "A message of a newer MeshCentral"}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getAction, AuditEntry::getTargetType, AuditEntry::getTargetId)
                .containsExactly(tuple(AuditAction.MESH_EVENT_OTHER, AuditTargetType.DEVICE, MACHINE_ID));
    }

    @Test
    void eventsOf_unknownTypeWithoutDevice_isOtherActionOfTheTenant() {
        // setup
        DeserializedDebeziumMessage message = message("updatePluginList", "{\"list\": []}");

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getAction, AuditEntry::getTargetType, AuditEntry::getTargetId)
                .containsExactly(tuple(AuditAction.MESH_EVENT_OTHER, AuditTargetType.TENANT, TENANT_ID));
    }

    @ParameterizedTest
    @MethodSource("accessChanges")
    void eventsOf_accessChange_targetFollowsTheKindOfRow(String type, String nodeId, String machineId, String row,
            AuditTargetType targetType, String targetId) {
        // setup
        DeserializedDebeziumMessage message = message(type, nodeId, row);
        IntegratedToolEnrichedData enriched = enriched(machineId);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, enriched);

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getAction, AuditEntry::getTargetType, AuditEntry::getTargetId)
                .containsExactly(tuple(AuditAction.MESH_ACCESS_CHANGE, targetType, targetId));
    }

    @Test
    void eventsOf_accountAccessChange_targetsTheChangedAccountNotTheAdmin() {
        // setup
        DeserializedDebeziumMessage message = message("user.accountchange", """
                {"userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
                 "username": "mesh@openframe.io",
                 "account": {"_id": "user/01f5414a-79b3-438d-a721-93e69066ce38/anna.smith@example.com",
                             "name": "anna.smith@example.com"},
                 "msgid": 67,
                 "msgArgs": ["anna.smith@example.com"]}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getAction, AuditEntry::getTargetType, AuditEntry::getTargetId,
                        AuditEntry::getTargetName)
                .containsExactly(tuple(AuditAction.MESH_ACCESS_CHANGE, AuditTargetType.TOOL_ACCOUNT, CHANGED_USER_ID,
                        "anna.smith@example.com"));
    }

    @Test
    void eventsOf_userRemovedFromDeviceGroup_targetNamedAfterTheGroup() {
        // setup
        DeserializedDebeziumMessage message = message("mesh.meshchange", USER_REMOVED_FROM_DEVICE_GROUP);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getTargetName()).containsExactly("OpenFrame");
    }

    @Test
    void eventsOf_userRemovedFromDeviceGroup_actorIsTheAdminByName() {
        // setup
        DeserializedDebeziumMessage message = message("mesh.meshchange", USER_REMOVED_FROM_DEVICE_GROUP);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor)
                .containsExactly(AuditActor.toolAccount(null, ADMIN_NAME, null));
    }

    @Test
    void eventsOf_deviceGroupChangeWithoutMessageId_actorIsTheAdminById() {
        // setup
        DeserializedDebeziumMessage message = message("mesh.meshchange", """
                {"username": "anna.smith@example.com",
                 "userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
                 "meshid": "mesh/01f5414a-79b3-438d-a721-93e69066ce38/FfnRE8d2RVnqkuo2",
                 "name": "OpenFrame",
                 "msg": "Added user anna.smith@example.com to device group OpenFrame"}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor)
                .containsExactly(AuditActor.toolAccount(ADMIN_ID, null, null));
    }

    @ParameterizedTest
    @CsvSource({"user.accountcreate, 64", "user.accountcreate, 65", "user.accountchange, 86", "user.accountremove, 63"})
    void eventsOf_rowNamesOnlyTheChangedAccount_actorIsSystem(String type, int msgId) {
        // setup
        DeserializedDebeziumMessage message = message(type, """
                {"userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/anna.smith@example.com",
                 "username": "anna.smith@example.com",
                 "msgid": %d}
                """.formatted(msgId));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor).containsExactly(AuditActor.system("MeshCentral"));
    }

    @Test
    void eventsOf_rowWithoutAnyAccount_actorIsSystem() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.agentlog", """
                {"msgid": 104, "msgArgs": ["C:\\\\Program Files\\\\Mesh Agent\\\\meshagent.dmp"]}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor).containsExactly(AuditActor.system("MeshCentral"));
    }

    @Test
    void eventsOf_guestUnderTheShareOwner_actorIsTheOwnerAndTheGuestIsInTheDetails() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.relaylog", """
                {"userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
                 "username": "mesh@openframe.io",
                 "msgid": 15,
                 "msgArgs": ["bxrmjy2lqysm", "83.175.186.191", "192.71.151.204"],
                 "guestname": "Bob Guest"}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor, event -> event.entry().getDetails().get("guestName"))
                .containsExactly(tuple(AuditActor.toolAccount(ADMIN_ID, ADMIN_NAME, null), "Bob Guest"));
    }

    @Test
    void eventsOf_guestWithoutAnAccount_actorIsTheGuest() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.agentlog", """
                {"msgid": 45,
                 "guestname": "Bob Guest",
                 "msgArgs": ["C:\\\\Users\\\\Public\\\\report.txt"]}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor)
                .containsExactly(AuditActor.toolAccount(null, "Bob Guest", null));
    }

    @Test
    void eventsOf_recordingInsideASession_givesNoEvent() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.recording", RECORDING_FINISHED);
        givenSessionByTime(Optional.of(SESSION));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).isEmpty();
    }

    @Test
    void eventsOf_recordingWithoutASession_isStoredOnTheDevice() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.recording", RECORDING_FINISHED);
        givenSessionByTime(Optional.empty());

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getAction, AuditEntry::getTargetType, AuditEntry::getTargetId)
                .containsExactly(tuple(AuditAction.REMOTE_RECORDING_CREATE, AuditTargetType.DEVICE, MACHINE_ID));
    }

    @Test
    void eventsOf_recordingWithAListOfAccounts_actorIsTheListedAccount() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.recording", RECORDING_FINISHED);
        givenSessionByTime(Optional.empty());

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor)
                .containsExactly(AuditActor.toolAccount(ADMIN_ID, null, null));
    }

    @Test
    void eventsOf_sharedDesktopWithAKnownRelayId_isAChildOfTheSessionStart() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.relaylog", SHARED_DESKTOP_STARTED);
        when(sessionLookupProvider.getIfAvailable()).thenReturn(sessionLookup);
        when(sessionLookup.findByRelayId(TENANT_ID, MACHINE_ID, RELAY_ID)).thenReturn(Optional.of(SESSION));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events)
                .extracting(event -> event.entry().getRemoteSessionId(), ToolAuditEvent::parentEventId,
                        ToolAuditEvent::rootEventId)
                .containsExactly(tuple("01MA4Q22BZHXJN1VTBCWPSZV5B", "start-event-1", "root-event-1"));
    }

    @Test
    void eventsOf_sharedDesktopWithAnUnknownRelayId_getsTheSessionByTimeAndNoParent() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.relaylog", SHARED_DESKTOP_STARTED);
        givenSessionByTime(Optional.of(SESSION));
        when(sessionLookup.findByRelayId(TENANT_ID, MACHINE_ID, RELAY_ID)).thenReturn(Optional.empty());

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events)
                .extracting(event -> event.entry().getRemoteSessionId(), ToolAuditEvent::parentEventId,
                        ToolAuditEvent::rootEventId)
                .containsExactly(tuple("01MA4Q22BZHXJN1VTBCWPSZV5B", null, null));
    }

    @Test
    void eventsOf_otherRowInsideASession_isNeverSearchedByRelayId() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.relaylog", TERMINAL_STARTED);
        givenSessionByTime(Optional.of(SESSION));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getRemoteSessionId(), ToolAuditEvent::parentEventId)
                .containsExactly(tuple("01MA4Q22BZHXJN1VTBCWPSZV5B", null));
        verify(sessionLookup, never()).findByRelayId(TENANT_ID, MACHINE_ID, "bxrmjy2lqysm");
    }

    @ParameterizedTest
    @CsvSource({"relay.relaylog, 15", "relay.relaylog, 11", "relay.relaylog, 143", "relay.relaylog, 144",
            "relay.relaylog, 145", "node.agentlog, 21", "node.agentlog, 22", "node.agentlog, 31", "node.agentlog, 32",
            "node.agentlog, 35", "node.agentlog, 36", "node.agentlog, 53"})
    void eventsOf_remoteDesktopRowInsideASession_actorIsTheTechnicianOfTheSession(String type, int msgId) {
        // setup
        DeserializedDebeziumMessage message = deviceMessage(type, rowOfTheAdmin(msgId));
        givenSessionByTime(Optional.of(SESSION));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor).containsExactly(AuditActor.user(TECHNICIAN_ID));
    }

    @ParameterizedTest
    @CsvSource({"relay.relaylog, 14", "relay.relaylog, 16", "node.agentlog, 45", "node.agentlog, 49", "node.agentlog, 25"})
    void eventsOf_filesTerminalOrPowerRowInsideASession_actorIsTheAccount(String type, int msgId) {
        // setup
        DeserializedDebeziumMessage message = deviceMessage(type, rowOfTheAdmin(msgId));
        givenSessionByTime(Optional.of(SESSION));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor)
                .containsExactly(AuditActor.toolAccount(ADMIN_ID, ADMIN_NAME, null));
    }

    @ParameterizedTest
    @ValueSource(ints = {27, 28, 29, 30, 34, 40, 41})
    void eventsOf_consentAnsweredInsideASession_actorIsTheDeviceUser(int msgId) {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.agentlog", rowOfTheAdmin(msgId));
        givenSessionByTime(Optional.of(SESSION));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor)
                .containsExactly(AuditActor.endUser(MACHINE_ID, List.of(), TENANT_ID));
    }

    @Test
    void eventsOf_consentAnsweredOnAnUnknownDevice_actorIsSystem() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.agentlog", rowOfTheAdmin(30));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor).containsExactly(AuditActor.system("MeshCentral"));
    }

    @ParameterizedTest
    @CsvSource({"node.addnode, MESH_DEVICE_ADD", "node.removenode, MESH_DEVICE_DELETE"})
    void eventsOf_deviceRowWithoutMessageId_hasItsOwnAction(String type, AuditAction action) {
        // setup
        DeserializedDebeziumMessage message = message(type, """
                {"msg": "Migrated device WIN-3A3KP1QG4VP"}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getAction()).containsExactly(action);
    }

    @Test
    void eventsOf_fileTransferWithoutMessageId_isAStartedFilesTunnel() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.relaylog", """
                {"userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
                 "username": "mesh@openframe.io",
                 "msg": "Started file transfer session"}
                """);
        givenSessionByTime(Optional.empty());

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getAction(),
                        event -> event.entry().getDetails().get("kind"))
                .containsExactly(tuple(AuditAction.REMOTE_TUNNEL_START, "files"));
    }

    @Test
    void eventsOf_remoteDesktopRowOutsideEverySession_actorIsTheAccount() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.agentlog", rowOfTheAdmin(21));
        givenSessionByTime(Optional.empty());

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor)
                .containsExactly(AuditActor.toolAccount(ADMIN_ID, ADMIN_NAME, null));
    }

    @ParameterizedTest
    @ValueSource(ints = {143, 144})
    void eventsOf_watcherJoinedOrLeft_actorIsSystem(int msgId) {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.relaylog", """
                {"msgid": %d}
                """.formatted(msgId));
        givenSessionByTime(Optional.of(SESSION));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::actor).containsExactly(AuditActor.system("MeshCentral"));
    }

    @Test
    void eventsOf_addedDevice_isFoundThroughTheDispatchIds() {
        // setup
        DeserializedDebeziumMessage message = addedDeviceMessage();
        when(machineIdCacheService.getMachine(TENANT_ID, ToolType.MESHCENTRAL, NODE_ID))
                .thenReturn(new CachedMachineInfo(MACHINE_ID, "vm114267", null, null));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getDeviceId, AuditEntry::getTargetId)
                .containsExactly(tuple(MACHINE_ID, MACHINE_ID));
    }

    @Test
    void eventsOf_addedDeviceNotLinkedYet_keepsTheNodeIdAndTheName() {
        // setup
        DeserializedDebeziumMessage message = addedDeviceMessage();
        when(machineIdCacheService.getMachine(TENANT_ID, ToolType.MESHCENTRAL, NODE_ID)).thenReturn(null);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getDeviceId, AuditEntry::getTargetName,
                        entry -> entry.getDetails().get("toolNodeId"))
                .containsExactly(tuple(null, "vm114267", NODE_ID));
    }

    @Test
    void eventsOf_deviceOfTheRowNotFound_keepsTheNodeId() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.turnon", "{\"msgid\": 132}");

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getDetails().get("toolNodeId")).containsExactly(NODE_ID);
    }

    @ParameterizedTest
    @ValueSource(ints = {46, 47})
    void eventsOf_deleteThatRemovedNoFile_isAFailure(int msgId) {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.agentlog", """
                {"msgid": %d, "msgArgs": ["C:\\\\Users\\\\Public\\\\report.txt", 0]}
                """.formatted(msgId));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getOutcome()).containsExactly(AuditOutcome.FAILURE);
    }

    @Test
    void eventsOf_deleteThatRemovedOneFile_isASuccess() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.agentlog", """
                {"msgid": 46, "msgArgs": ["C:\\\\Users\\\\Public/of_upload_test.txt", 1]}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getOutcome()).containsExactly(AuditOutcome.SUCCESS);
    }

    @Test
    void eventsOf_sharedDesktopLeftAfterZeroSeconds_isASuccess() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.relaylog", """
                {"msgid": 144, "msgArgs": ["01MA4Q22BZHXJN1VTBCWPSZV5B.2.r3rd29tom2kh", 0]}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getOutcome()).containsExactly(AuditOutcome.SUCCESS);
    }

    @Test
    void eventsOf_failedSignIn_isRefusedWithItsReason() {
        // setup
        DeserializedDebeziumMessage message = message("authfail", """
                {"username": "mesh@openframe.io",
                 "userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
                 "msgid": 108,
                 "msgArgs": ["83.175.186.191", "Chrome/143", "Windows/10"]}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, withoutDevice());

        // verifications
        assertThat(events).extracting(ToolAuditEvent::entry)
                .extracting(AuditEntry::getOutcome, AuditEntry::getReason)
                .containsExactly(tuple(AuditOutcome.REFUSED, "WRONG_SECOND_FACTOR"));
    }

    @ParameterizedTest
    @ValueSource(ints = {21, 22})
    void eventsOf_clipboardRow_keepsOnlyTheByteCount(int msgId) {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.agentlog", """
                {"msgid": %d, "msg": "Getting clipboard content, 27 byte(s)", "msgArgs": [27]}
                """.formatted(msgId));

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getDetails()).singleElement(MAP)
                .containsEntry("byteCount", 27L)
                .doesNotContainKeys("message", "messageArgs");
    }

    @Test
    void eventsOf_terminalStarted_detailsNameTheKindOfTunnel() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("relay.relaylog", TERMINAL_STARTED);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getDetails()).singleElement(MAP)
                .containsEntry("kind", "terminal");
    }

    @Test
    void eventsOf_desktopRejectedByTheDeviceUser_detailsHoldTheAnswer() {
        // setup
        DeserializedDebeziumMessage message = deviceMessage("node.agentlog", """
                {"userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
                 "username": "mesh@openframe.io",
                 "msgid": 34,
                 "msg": "Failed to start remote desktop after local user rejected (83.175.186.191)"}
                """);

        // execution
        List<ToolAuditEvent> events = meshAuditEvents.eventsOf(message, onDevice());

        // verifications
        assertThat(events).extracting(event -> event.entry().getDetails()).singleElement(MAP)
                .containsEntry("answer", "rejected");
    }

    private static Stream<Arguments> accessChanges() {
        String deviceRights = """
                {"userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io", "msgid": 61}
                """;
        String deviceGroupMember = """
                {"meshid": "mesh/01f5414a-79b3-438d-a721-93e69066ce38/FfnRE8d2RVnqkuo2", "msgid": 72}
                """;
        String userGroup = """
                {"ugrpid": "ugrp/01f5414a-79b3-438d-a721-93e69066ce38/tV3nKq8ZrB5mXw", "msgid": 163}
                """;
        return Stream.of(
                Arguments.of("node.changenode", NODE_ID, MACHINE_ID, deviceRights, AuditTargetType.DEVICE, MACHINE_ID),
                Arguments.of("mesh.meshchange", null, null, deviceGroupMember, AuditTargetType.MESH_DEVICE_GROUP,
                        GROUP_ID),
                Arguments.of("ugrp.usergroupchange", null, null, userGroup, AuditTargetType.TENANT, TENANT_ID));
    }

    private void givenSessionByTime(Optional<RemoteSessionAuditIds> session) {
        when(sessionLookupProvider.getIfAvailable()).thenReturn(sessionLookup);
        when(sessionLookup.findByMachineIdAndTime(TENANT_ID, MACHINE_ID, Instant.ofEpochMilli(EVENT_TIME)))
                .thenReturn(session);
    }

    private static String rowOfTheAdmin(int msgId) {
        return """
                {"userid": "user/01f5414a-79b3-438d-a721-93e69066ce38/mesh@openframe.io",
                 "username": "mesh@openframe.io",
                 "msgid": %d}
                """.formatted(msgId);
    }

    private static DeserializedDebeziumMessage addedDeviceMessage() {
        return message("node.addnode", """
                {"msgid": 84,
                 "msgArgs": ["vm114267", "OpenFrame"],
                 "ids": ["*",
                         "mesh/01f5414a-79b3-438d-a721-93e69066ce38/FfnRE8d2RVnqkuo2",
                         "node/01f5414a-79b3-438d-a721-93e69066ce38/6HDBjv2hmF00ifGE"]}
                """);
    }

    private static DeserializedDebeziumMessage message(String type, String row) {
        return message(type, null, row);
    }

    private static DeserializedDebeziumMessage deviceMessage(String type, String row) {
        return message(type, NODE_ID, row);
    }

    private static DeserializedDebeziumMessage message(String type, String nodeId, String row) {
        return DeserializedDebeziumMessage.builder()
                .toolEventId("mesh-event-1")
                .sourceEventType(type)
                .agentId(nodeId)
                .eventTimestamp(EVENT_TIME)
                .debeziumMessage(row)
                .build();
    }

    private static IntegratedToolEnrichedData onDevice() {
        return enriched(MACHINE_ID);
    }

    private static IntegratedToolEnrichedData withoutDevice() {
        return enriched(null);
    }

    private static IntegratedToolEnrichedData enriched(String machineId) {
        return IntegratedToolEnrichedData.builder()
                .tenantId(TENANT_ID)
                .machineId(machineId)
                .build();
    }
}
