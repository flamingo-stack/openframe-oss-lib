package com.openframe.data.model.audit;

import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.model.audit.FleetProxyCall.FleetRecord;
import com.openframe.data.model.audit.FleetProxyCall.Operation;
import com.openframe.data.model.audit.FleetProxyCall.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static com.openframe.data.document.audit.AuditOutcome.FAILURE;
import static com.openframe.data.document.audit.AuditOutcome.REFUSED;
import static com.openframe.data.document.audit.AuditOutcome.SUCCESS;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.HOST_SYNC;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.LABEL_CREATE;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.LABEL_DELETE;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.LIVE_QUERY_RUN;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.POLICY_CREATE;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.POLICY_DELETE;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.POLICY_DEVICES_SET;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.POLICY_UPDATE;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.QUERY_CREATE;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.QUERY_DELETE;
import static com.openframe.data.model.audit.FleetProxyCall.Operation.QUERY_UPDATE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;

class FleetCallResultTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final ToolAnswer DONE = new ToolAnswer(200, "{}");
    private static final ToolAnswer REFUSED_BY_FLEET = new ToolAnswer(422, "{\"message\":\"Validation Failed\"}");
    private static final FleetRecord POLICY_7 = new FleetRecord(Subject.POLICY, "7");
    private static final Map<String, String> MACHINE_OF_HOST_1 = Map.of("1", "machine-1");

    @Test
    void hostIds_devicesSet_namesTheChosenAndTheFormerDevicesOnce() {
        // setup
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":2},{\"id\":3}]}");
        FleetCallResult result = devicesSet("{\"host_ids\":[1,2]}", DONE, Map.of(POLICY_7, before));

        // execution
        List<String> hostIds = result.hostIds();

        // verifications
        assertThat(hostIds).containsExactly("1", "2", "3");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "LIVE_QUERY_RUN | {\"selected\":{\"hosts\":[1,2]}}",
            "LABEL_CREATE   | {\"host_ids\":[1,2]}"
    })
    void hostIds_devicesNamedInTheRequest_areThoseDevices(Operation operation, String request) {
        // setup
        FleetCallResult result = new FleetCallResult(operation, null, json(request), DONE, Map.of());

        // execution
        List<String> hostIds = result.hostIds();

        // verifications
        assertThat(hostIds).containsExactly("1", "2");
    }

    @Test
    void entries_deviceSynced_namesTheDevice() {
        // setup
        FleetCallResult result = new FleetCallResult(HOST_SYNC, "1", json("{}"), DONE, Map.of());

        // execution
        List<AuditEntry> entries = result.entries(MACHINE_OF_HOST_1);

        // verifications
        assertThat(entries).extracting(AuditEntry::getTargetId, AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(tuple("machine-1", "machine-1", Map.of()));
    }

    @Test
    void entries_deviceWithoutAConnection_keepsItsFleetId() {
        // setup
        FleetCallResult result = new FleetCallResult(HOST_SYNC, "2", json("{}"), DONE, Map.of());

        // execution
        List<AuditEntry> entries = result.entries(MACHINE_OF_HOST_1);

        // verifications
        assertThat(entries).extracting(AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(tuple(null, Map.of("toolNodeId", "2")));
    }

    @Test
    void entries_queryCreated_describesTheQueryFleetSaved() {
        // setup
        JsonNode request = json("{\"name\":\"Uptime\",\"query\":\"SELECT 1\"}");
        ToolAnswer answer = new ToolAnswer(200, """
                {"query":{"id":12,"name":"Uptime of all","query":"SELECT 2;","description":"Reads the uptime",
                "platform":"darwin","interval":3600}}""");
        FleetCallResult result = new FleetCallResult(QUERY_CREATE, null, request, answer, Map.of());

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        Map<String, Object> details = Map.of(
                "query", "SELECT 2;",
                "description", "Reads the uptime",
                "platform", "darwin",
                "intervalSeconds", 3600,
                "fields", List.of("name", "query"));
        assertThat(entries).extracting(AuditEntry::getOutcome, AuditEntry::getTargetId, AuditEntry::getTargetName,
                AuditEntry::getDetails).containsExactly(tuple(SUCCESS, "12", "Uptime of all", details));
    }

    @Test
    void entries_policyCreateRefused_describesTheRequestedPolicyAndTheReason() {
        // setup
        JsonNode request = json("{\"name\":\"Firewall\",\"query\":\"SELECT 1\"}");
        FleetCallResult result = new FleetCallResult(POLICY_CREATE, null, request, REFUSED_BY_FLEET, Map.of());

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        assertThat(entries).singleElement().returns(REFUSED, AuditEntry::getOutcome)
                .returns("Validation Failed", AuditEntry::getReason)
                .returns(null, AuditEntry::getTargetId).returns("Firewall", AuditEntry::getTargetName)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("query", "SELECT 1");
    }

    @Test
    void entries_labelCreatedWithDeviceIds_namesTheirMachines() {
        // setup
        JsonNode request = json("{\"name\":\"Laptops\",\"host_ids\":[1,2]}");
        FleetCallResult result = new FleetCallResult(LABEL_CREATE, null, request, DONE, Map.of());

        // execution
        List<AuditEntry> entries = result.entries(MACHINE_OF_HOST_1);

        // verifications
        assertThat(entries).singleElement().extracting(AuditEntry::getDetails, MAP)
                .containsEntry("machineIds", List.of("machine-1", "2"));
    }

    @Test
    void entries_labelCreatedWithHostnames_keepsTheHostnames() {
        // setup
        JsonNode request = json("{\"name\":\"Laptops\",\"hosts\":[\"LAPTOP-7F3A\"]}");
        FleetCallResult result = new FleetCallResult(LABEL_CREATE, null, request, DONE, Map.of());

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        assertThat(entries).singleElement().extracting(AuditEntry::getDetails, MAP)
                .containsEntry("machineIds", List.of("LAPTOP-7F3A"));
    }

    @Test
    void entries_policyUpdated_keepsOnlyTheChangedFields() {
        // setup
        JsonNode request = json("{\"name\":\"Firewall on\",\"platform\":\"darwin\",\"resolution\":\"\"}");
        JsonNode before = json("{\"name\":\"Firewall\",\"platform\":\"darwin\"}");
        ToolAnswer answer = policyAnswer("{\"name\":\"Firewall on\",\"platform\":\"darwin\",\"resolution\":\"\"}");
        FleetCallResult result = policyUpdate(request, answer, before);

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        Map<String, AuditChange> changes = Map.of("name", new AuditChange("Firewall", "Firewall on"));
        assertThat(entries).extracting(AuditEntry::getTargetId, AuditEntry::getTargetName, AuditEntry::getChanges)
                .containsExactly(tuple("7", "Firewall", changes));
    }

    @Test
    void entries_fleetSavedAnotherValueThanAsked_keepsTheSavedValue() {
        // setup
        FleetCallResult result = queryUpdate("{\"logging\":\"\"}", "{\"name\":\"Uptime\",\"logging\":\"snapshot\"}",
                "{\"name\":\"Uptime\",\"logging\":\"differential\"}");

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        assertThat(entries).extracting(AuditEntry::getChanges)
                .containsExactly(Map.of("logging", new AuditChange("differential", "snapshot")));
    }

    @Test
    void entries_querySavedWithoutAChange_isNoEvent() {
        // setup
        FleetCallResult result = queryUpdate("{\"name\":\"Uptime\",\"labels_include_any\":[]}", "{\"name\":\"Uptime\"}",
                "{\"name\":\"Uptime\"}");

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        assertThat(entries).isEmpty();
    }

    @Test
    void entries_policyUpdateRefused_describesTheRequestedChange() {
        // setup
        JsonNode request = json("{\"name\":\"Firewall on\",\"query\":\"SELECT\"}");
        FleetCallResult result = policyUpdate(request, REFUSED_BY_FLEET, json("{\"name\":\"Firewall\"}"));

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        assertThat(entries).singleElement().returns(REFUSED, AuditEntry::getOutcome)
                .returns("Firewall", AuditEntry::getTargetName).extracting(AuditEntry::getDetails, MAP)
                .containsEntry("name", "Firewall on").containsEntry("query", "SELECT")
                .containsEntry("fields", List.of("name", "query"));
    }

    @Test
    void entries_policyUpdatedButNotReadBefore_describesTheRequestedChange() {
        // setup
        JsonNode request = json("{\"name\":\"Firewall on\"}");
        FleetCallResult result = new FleetCallResult(POLICY_UPDATE, "7", request,
                policyAnswer("{\"name\":\"Firewall on\"}"), Map.of());

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        assertThat(entries).singleElement().returns(SUCCESS, AuditEntry::getOutcome)
                .returns("Firewall on", AuditEntry::getTargetName)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("name", "Firewall on");
    }

    @Test
    void entries_policyDeleteRefusedWithoutIds_isOneEventWithoutAPolicy() {
        // setup
        FleetCallResult result = new FleetCallResult(POLICY_DELETE, null, json("{}"), REFUSED_BY_FLEET, Map.of());

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        assertThat(entries).extracting(AuditEntry::getOutcome, AuditEntry::getTargetId)
                .containsExactly(tuple(REFUSED, null));
    }

    @Test
    void entries_queryDeleted_keepsItsText() {
        // setup
        JsonNode before = json("{\"name\":\"Uptime\",\"query\":\"SELECT * FROM uptime\"}");
        Map<FleetRecord, JsonNode> beforeByRecord = Map.of(new FleetRecord(Subject.QUERY, "7"), before);
        FleetCallResult result = new FleetCallResult(QUERY_DELETE, "7", json("{}"), DONE, beforeByRecord);

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        assertThat(entries).extracting(AuditEntry::getTargetName, AuditEntry::getDetails)
                .containsExactly(tuple("Uptime", Map.of("query", "SELECT * FROM uptime")));
    }

    @Test
    void entries_labelDeleted_hasNoQueryText() {
        // setup
        JsonNode before = json("{\"name\":\"Laptops\",\"query\":\"\"}");
        Map<FleetRecord, JsonNode> beforeByRecord = Map.of(new FleetRecord(Subject.LABEL, "7"), before);
        FleetCallResult result = new FleetCallResult(LABEL_DELETE, "7", json("{}"), DONE, beforeByRecord);

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        assertThat(entries).extracting(AuditEntry::getTargetName, AuditEntry::getDetails)
                .containsExactly(tuple("Laptops", Map.of()));
    }

    @Test
    void entries_devicesSet_namesTheAddedAndTheRemovedDevices() {
        // setup
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":2},{\"id\":3}]}");
        FleetCallResult result = devicesSet("{\"host_ids\":[1,2]}", DONE, Map.of(POLICY_7, before));
        Map<String, String> machineIdByHostId = Map.of(
                "1", "machine-1",
                "2", "machine-2",
                "3", "machine-3");

        // execution
        List<AuditEntry> entries = result.entries(machineIdByHostId);

        // verifications
        Map<String, Object> details = Map.of(
                "added", List.of("machine-1"),
                "removed", List.of("machine-3"));
        assertThat(entries).extracting(AuditEntry::getTargetName, AuditEntry::getDetails)
                .containsExactly(tuple("Firewall on", details));
    }

    @Test
    void entries_sameDevicesSetAgain_isNoEvent() {
        // setup
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":2},{\"id\":1}]}");
        FleetCallResult result = devicesSet("{\"host_ids\":[1,2]}", DONE, Map.of(POLICY_7, before));

        // execution
        List<AuditEntry> entries = result.entries(MACHINE_OF_HOST_1);

        // verifications
        assertThat(entries).isEmpty();
    }

    @Test
    void entries_devicesSetFailed_namesTheChosenDevices() {
        // setup
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":1}]}");
        FleetCallResult result = devicesSet("{\"host_ids\":[1]}", ToolAnswer.NONE, Map.of(POLICY_7, before));

        // execution
        List<AuditEntry> entries = result.entries(MACHINE_OF_HOST_1);

        // verifications
        assertThat(entries).extracting(AuditEntry::getOutcome, AuditEntry::getDetails)
                .containsExactly(tuple(FAILURE, Map.of("machineIds", List.of("machine-1"))));
    }

    @Test
    void entries_devicesSetOnAPolicyNotReadBefore_namesTheChosenDevices() {
        // setup
        FleetCallResult result = devicesSet("{\"host_ids\":[1]}", DONE, Map.of());

        // execution
        List<AuditEntry> entries = result.entries(MACHINE_OF_HOST_1);

        // verifications
        assertThat(entries).extracting(AuditEntry::getOutcome, AuditEntry::getDetails)
                .containsExactly(tuple(SUCCESS, Map.of("machineIds", List.of("machine-1"))));
    }

    @Test
    void entries_savedQueryRunOnDevicesAndALabel_isOneEventPerDeviceWithTheSavedTextAndTheLabel() {
        // setup
        JsonNode request = json("""
                {"query":"SELECT typed","query_id":5,"selected":{"hosts":[1,2],"labels":[6]}}""");
        Map<FleetRecord, JsonNode> beforeByRecord = Map.of(
                new FleetRecord(Subject.QUERY, "5"), json("{\"name\":\"Uptime\",\"query\":\"SELECT saved\"}"),
                new FleetRecord(Subject.LABEL, "6"), json("{\"name\":\"All Hosts\",\"query\":\"select 1;\"}"));
        FleetCallResult result = new FleetCallResult(LIVE_QUERY_RUN, null, request, DONE, beforeByRecord);
        Map<String, String> machineIdByHostId = Map.of(
                "1", "machine-1",
                "2", "machine-2");

        // execution
        List<AuditEntry> entries = result.entries(machineIdByHostId);

        // verifications
        Map<String, Object> details = Map.of(
                "query", "SELECT saved",
                "label", List.of("All Hosts"));
        assertThat(entries).extracting(AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(tuple("machine-1", details), tuple("machine-2", details));
    }

    @Test
    void entries_liveQueryOnLabels_isOneEventWithTheirNames() {
        // setup
        JsonNode request = json("{\"query\":\"SELECT typed\",\"selected\":{\"labels\":[6,8]}}");
        Map<FleetRecord, JsonNode> beforeByRecord =
                Map.of(new FleetRecord(Subject.LABEL, "6"), json("{\"name\":\"All Hosts\",\"query\":\"select 1;\"}"));
        FleetCallResult result = new FleetCallResult(LIVE_QUERY_RUN, null, request, DONE, beforeByRecord);

        // execution
        List<AuditEntry> entries = result.entries(Map.of());

        // verifications
        Map<String, Object> details = Map.of(
                "query", "SELECT typed",
                "label", List.of("All Hosts", "8"));
        assertThat(entries).extracting(AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(tuple(null, details));
    }

    private static FleetCallResult policyUpdate(JsonNode request, ToolAnswer answer, JsonNode before) {
        return new FleetCallResult(POLICY_UPDATE, "7", request, answer, Map.of(POLICY_7, before));
    }

    private static FleetCallResult queryUpdate(String request, String saved, String before) {
        ToolAnswer answer = new ToolAnswer(200, "{\"query\":" + saved + "}");
        Map<FleetRecord, JsonNode> beforeByRecord = Map.of(new FleetRecord(Subject.QUERY, "7"), json(before));
        return new FleetCallResult(QUERY_UPDATE, "7", json(request), answer, beforeByRecord);
    }

    private static FleetCallResult devicesSet(String request, ToolAnswer answer,
                                              Map<FleetRecord, JsonNode> beforeByRecord) {
        return new FleetCallResult(POLICY_DEVICES_SET, "7", json(request), answer, beforeByRecord);
    }

    private static ToolAnswer policyAnswer(String policy) {
        return new ToolAnswer(200, "{\"policy\":" + policy + "}");
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }
}
