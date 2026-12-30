package com.openframe.data.model.audit;

import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOriginTool;
import com.openframe.data.document.device.Machine;
import com.openframe.data.model.audit.FleetProxyCall.FleetRecordId;
import com.openframe.data.model.audit.FleetProxyCall.Operation;
import com.openframe.data.model.audit.FleetProxyCall.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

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

class FleetAuditDataTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final ToolAnswer DONE = new ToolAnswer(200, "{}");
    private static final ToolAnswer REFUSED_BY_FLEET =
            new ToolAnswer(422, "{\"errors\":[{\"name\":\"query\",\"reason\":\"Invalid query\"}]}");
    private static final JsonNode NOT_READ = MissingNode.getInstance();
    private static final FleetRecordId POLICY_7 = new FleetRecordId(Subject.POLICY, "7");
    private static final Map<String, String> MACHINE_OF_HOST_1 = Map.of("1", "machine-1");
    private static final Map<String, String> MACHINES_OF_HOSTS_1_AND_3 = Map.of(
            "1", "machine-1",
            "3", "machine-3");

    @ParameterizedTest
    @CsvSource({
            "POLICY_DEVICES_SET, POLICY",
            "QUERY_DEVICES_SET,  QUERY"
    })
    void hostIds_devicesSet_areTheAddedAndTheRemovedDevices(Operation operation, Subject subject) {
        // setup
        FleetAuditData auditData = deviceReplaced(operation, subject);

        // execution
        List<String> hostIds = auditData.hostIds();

        // verifications
        assertThat(hostIds).containsExactly("1", "3");
    }

    @Test
    void hostIds_devicesSetFailed_areTheChosenDevices() {
        // setup
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":1}]}");
        FleetAuditData auditData = devicesSet("{\"host_ids\":[1,2]}", REFUSED_BY_FLEET, before);

        // execution
        List<String> hostIds = auditData.hostIds();

        // verifications
        assertThat(hostIds).containsExactly("1", "2");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "LIVE_QUERY_RUN | {\"selected\":{\"hosts\":[1,2]}}",
            "LABEL_CREATE   | {\"host_ids\":[1,2]}"
    })
    void hostIds_callRefused_areTheDevicesNamedInTheRequest(Operation operation, String request) {
        // setup
        FleetAuditData auditData = new FleetAuditData(operation, null, json(request), REFUSED_BY_FLEET, Map.of());

        // execution
        List<String> hostIds = auditData.hostIds();

        // verifications
        assertThat(hostIds).containsExactly("1", "2");
    }

    @Test
    void hostIds_labelCreatedWithHostnames_areTheDevicesFleetFound() {
        // setup
        FleetAuditData auditData = labelCreatedWithHostnames();

        // execution
        List<String> hostIds = auditData.hostIds();

        // verifications
        assertThat(hostIds).containsExactly("1");
    }

    @Test
    void hostIds_policiesDeleted_areTheDevicesTheyRanOn() {
        // setup
        Map<FleetRecordId, JsonNode> fleetRecordsBeforeChange = Map.of(
                POLICY_7, json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":1},{\"id\":2}]}"),
                new FleetRecordId(Subject.POLICY, "8"),
                json("{\"name\":\"Uptime\",\"hosts_include_any\":[{\"id\":2}]}"));
        JsonNode request = json("{\"ids\":[7,8]}");
        FleetAuditData auditData = new FleetAuditData(POLICY_DELETE, null, request, DONE, fleetRecordsBeforeChange);

        // execution
        List<String> hostIds = auditData.hostIds();

        // verifications
        assertThat(hostIds).containsExactlyInAnyOrder("1", "2");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "LABEL_DELETE | LABEL | {\"host_ids\":[1,2]}",
            "QUERY_DELETE | QUERY | {\"hosts_include_any\":[{\"id\":1},{\"id\":2}]}"
    })
    void hostIds_labelOrQueryDeleted_areItsDevices(Operation operation, Subject subject, String before) {
        // setup
        Map<FleetRecordId, JsonNode> fleetRecordsBeforeChange = Map.of(new FleetRecordId(subject, "7"), json(before));
        FleetAuditData auditData = new FleetAuditData(operation, "7", json("{}"), DONE, fleetRecordsBeforeChange);

        // execution
        List<String> hostIds = auditData.hostIds();

        // verifications
        assertThat(hostIds).containsExactly("1", "2");
    }

    @Test
    void events_deviceSynced_namesTheDevice() {
        // setup
        FleetAuditData auditData = new FleetAuditData(HOST_SYNC, "1", json("{}"), DONE, Map.of());

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        assertThat(entries).singleElement().returns("machine-1", AuditEntry::getTargetId)
                .returns("machine-1", AuditEntry::getDeviceId).returns(AuditOriginTool.FLEET, AuditEntry::getOriginTool)
                .returns(Map.of(), AuditEntry::getDetails);
    }

    @Test
    void events_deviceWithoutAConnection_keepsItsFleetId() {
        // setup
        FleetAuditData auditData = new FleetAuditData(HOST_SYNC, "2", json("{}"), DONE, Map.of());

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        assertThat(entries).extracting(AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(tuple(null, Map.of("toolNodeId", "2")));
    }

    @Test
    void events_queryCreated_describesTheQueryFleetSaved() {
        // setup
        JsonNode request = json("{\"name\":\"Uptime\",\"query\":\"SELECT 1\"}");
        ToolAnswer answer = new ToolAnswer(200, """
                {"query":{"id":12,"name":"Uptime of all","query":"SELECT 2;","description":"Reads the uptime",
                "platform":"darwin","interval":3600}}""");
        FleetAuditData auditData = new FleetAuditData(QUERY_CREATE, null, request, answer, Map.of());

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        Map<String, Object> details = Map.of(
                "query", "SELECT 2;",
                "description", "Reads the uptime",
                "platform", "darwin",
                "intervalSeconds", 3600,
                "fields", List.of("name", "query"));
        assertThat(entries).extracting(AuditEntry::getOutcome, AuditEntry::getTargetId, AuditEntry::getTargetName,
                AuditEntry::plainDetails).containsExactly(tuple(SUCCESS, "12", "Uptime of all", details));
    }

    @Test
    void events_policyCreateRefused_describesTheRequestedPolicyAndTheReason() {
        // setup
        JsonNode request = json("{\"name\":\"Firewall\",\"query\":\"SELECT 1\"}");
        FleetAuditData auditData = new FleetAuditData(POLICY_CREATE, null, request, REFUSED_BY_FLEET, Map.of());

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).singleElement().returns(REFUSED, AuditEntry::getOutcome)
                .returns("Invalid query", AuditEntry::getReason)
                .returns(null, AuditEntry::getTargetId).returns("Firewall", AuditEntry::getTargetName)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("query", "SELECT 1");
    }

    @Test
    void events_copyOfAnotherQueryRefused_doesNotNameTheOtherQueryAsTheTarget() {
        // setup
        JsonNode request = json("{\"id\":12,\"name\":\"Uptime\",\"query\":\"SELECT 1\"}");
        FleetAuditData auditData = new FleetAuditData(QUERY_CREATE, null, request, REFUSED_BY_FLEET, Map.of());

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).singleElement().returns(null, AuditEntry::getTargetId)
                .returns("Uptime", AuditEntry::getTargetName);
    }

    @Test
    void events_labelCreatedWithHostnames_namesTheDevicesFleetFound() {
        // setup
        FleetAuditData auditData = labelCreatedWithHostnames();

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        assertThat(entries).singleElement().returns("42", AuditEntry::getTargetId)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("machineIds", List.of("machine-1"));
    }

    @Test
    void events_labelWithHostnamesRefused_keepsTheRequestedHostnames() {
        // setup
        JsonNode request = json("{\"name\":\"Laptops\",\"hosts\":[\"LAPTOP-7F3A\"]}");
        FleetAuditData auditData = new FleetAuditData(LABEL_CREATE, null, request, REFUSED_BY_FLEET, Map.of());

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).singleElement().extracting(AuditEntry::getDetails, MAP)
                .containsEntry("machineIds", List.of("LAPTOP-7F3A"));
    }

    @Test
    void events_policyUpdated_keepsOnlyTheChangedFields() {
        // setup
        JsonNode request = json("{\"name\":\"Firewall on\",\"platform\":\"darwin\",\"resolution\":\"\"}");
        JsonNode before = json("{\"name\":\"Firewall\",\"platform\":\"darwin\"}");
        ToolAnswer answer = policyAnswer("{\"name\":\"Firewall on\",\"platform\":\"darwin\",\"resolution\":\"\"}");
        FleetAuditData auditData = policyUpdate(request, answer, before);

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        Map<String, AuditChange> changes = Map.of("name", new AuditChange("Firewall", "Firewall on"));
        assertThat(entries).extracting(AuditEntry::getTargetId, AuditEntry::getTargetName, AuditEntry::getChanges)
                .containsExactly(tuple("7", "Firewall on", changes));
    }

    @Test
    void events_fleetSavedAnotherValueThanAsked_keepsTheSavedValue() {
        // setup
        FleetAuditData auditData = queryUpdate("{\"logging\":\"\"}", "{\"name\":\"Uptime\",\"logging\":\"snapshot\"}",
                "{\"name\":\"Uptime\",\"logging\":\"differential\"}");

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).extracting(AuditEntry::getChanges)
                .containsExactly(Map.of("logging", new AuditChange("differential", "snapshot")));
    }

    @Test
    void events_queryIntervalUpdated_isStoredInSeconds() {
        // setup
        FleetAuditData auditData = queryUpdate("{\"interval\":60}", "{\"name\":\"Uptime\",\"interval\":60}",
                "{\"name\":\"Uptime\",\"interval\":300}");

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).extracting(AuditEntry::getChanges)
                .containsExactly(Map.of("intervalSeconds", new AuditChange(300, 60)));
    }

    @Test
    void events_querySavedWithoutAChange_isNoEvent() {
        // setup
        FleetAuditData auditData = queryUpdate("{\"name\":\"Uptime\",\"labels_include_any\":[]}",
                "{\"name\":\"Uptime\"}",
                "{\"name\":\"Uptime\"}");

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).isEmpty();
    }

    @Test
    void events_policyUpdateRefused_describesTheRequestedChange() {
        // setup
        JsonNode request = json("{\"name\":\"Firewall on\",\"query\":\"SELECT\"}");
        FleetAuditData auditData = policyUpdate(request, REFUSED_BY_FLEET, json("{\"name\":\"Firewall\"}"));

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).singleElement().returns(REFUSED, AuditEntry::getOutcome)
                .returns("Firewall", AuditEntry::getTargetName).extracting(AuditEntry::plainDetails, MAP)
                .containsEntry("name", "Firewall on").containsEntry("query", "SELECT")
                .containsEntry("fields", List.of("name", "query"));
    }

    @Test
    void events_policyUpdatedButNotReadBefore_describesTheRequestedChange() {
        // setup
        JsonNode request = json("{\"name\":\"Firewall on\"}");
        ToolAnswer answer = policyAnswer("{\"name\":\"Firewall on\"}");
        FleetAuditData auditData = policyUpdate(request, answer, NOT_READ);

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).singleElement().returns(SUCCESS, AuditEntry::getOutcome)
                .returns("Firewall on", AuditEntry::getTargetName)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("name", "Firewall on");
    }

    @Test
    void events_policyDeleteRefusedWithoutIds_isOneEventWithoutAPolicy() {
        // setup
        FleetAuditData auditData = new FleetAuditData(POLICY_DELETE, null, json("{}"), REFUSED_BY_FLEET, Map.of());

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).extracting(AuditEntry::getOutcome, AuditEntry::getTargetId)
                .containsExactly(tuple(REFUSED, null));
    }

    @Test
    void events_policyDeleteWithoutIdsAccepted_isNoEvent() {
        // setup
        FleetAuditData auditData = new FleetAuditData(POLICY_DELETE, null, json("{}"), DONE, Map.of());

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).isEmpty();
    }

    @Test
    void events_queryDeleted_keepsItsTextAndDevices() {
        // setup
        JsonNode before = json("{\"name\":\"Uptime\",\"query\":\"SELECT 1\",\"hosts_include_any\":[{\"id\":1}]}");
        Map<FleetRecordId, JsonNode> fleetRecordsBeforeChange = Map.of(new FleetRecordId(Subject.QUERY, "7"), before);
        FleetAuditData auditData = new FleetAuditData(QUERY_DELETE, "7", json("{}"), DONE, fleetRecordsBeforeChange);

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        assertThat(entries).singleElement().returns("Uptime", AuditEntry::getTargetName)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("query", "SELECT 1")
                .containsEntry("machineIds", List.of("machine-1"));
    }

    @Test
    void events_labelOfChosenDevicesDeleted_keepsItsDevices() {
        // setup
        FleetAuditData auditData = labelDeleted("{\"name\":\"Laptops\",\"query\":\"\",\"host_ids\":[1,2]}");

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        assertThat(entries).singleElement().returns("Laptops", AuditEntry::getTargetName)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("query", null)
                .containsEntry("machineIds", List.of("machine-1", "2"));
    }

    @Test
    void events_labelOfAQueryDeleted_keepsTheNumberOfItsDevices() {
        // setup
        FleetAuditData auditData =
                labelDeleted("{\"name\":\"Linux\",\"query\":\"SELECT 1\",\"host_count\":40,\"host_ids\":null}");

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).singleElement().extracting(AuditEntry::getDetails, MAP)
                .containsEntry("deviceCount", 40)
                .containsEntry("machineIds", List.of());
    }

    @ParameterizedTest
    @CsvSource({
            "POLICY_DEVICES_SET, POLICY",
            "QUERY_DEVICES_SET,  QUERY"
    })
    void hasSeveralChangedDevices_oneAddedAndAnotherRemoved_isTrue(Operation operation, Subject subject) {
        // setup
        FleetAuditData auditData = deviceReplaced(operation, subject);

        // execution
        boolean hasSeveralChangedDevices = auditData.hasSeveralChangedDevices();

        // verifications
        assertThat(hasSeveralChangedDevices).isTrue();
    }

    @Test
    void hasSeveralChangedDevices_oneDeviceAdded_isFalse() {
        // setup
        FleetAuditData auditData = devicesSet("{\"host_ids\":[1]}", DONE, json("{}"));

        // execution
        boolean hasSeveralChangedDevices = auditData.hasSeveralChangedDevices();

        // verifications
        assertThat(hasSeveralChangedDevices).isFalse();
    }

    @Test
    void hasSeveralChangedDevices_devicesSetRefused_isFalse() {
        // setup
        FleetAuditData auditData = devicesSet("{\"host_ids\":[1,2]}", REFUSED_BY_FLEET, json("{}"));

        // execution
        boolean hasSeveralChangedDevices = auditData.hasSeveralChangedDevices();

        // verifications
        assertThat(hasSeveralChangedDevices).isFalse();
    }

    @Test
    void events_oneDeviceAdded_isTheEventOfThatDevice() {
        // setup
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":2}]}");
        FleetAuditData auditData = devicesSet("{\"host_ids\":[1,2]}", DONE, before);

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        Map<String, Object> details = Map.of(
                "added", List.of("machine-1"),
                "removed", List.of());
        assertThat(entries).extracting(AuditEntry::getTargetName, AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(tuple("Firewall on", "machine-1", details));
    }

    @Test
    void events_devicesSentInAFieldFleetIgnores_areNotStoredAsAdded() {
        // setup
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":1}]}");
        FleetAuditData auditData = devicesSet("{\"hosts_include_any\":[{\"id\":2}]}", DONE, before);

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        Map<String, Object> details = Map.of(
                "added", List.of(),
                "removed", List.of("machine-1"));
        assertThat(entries).extracting(AuditEntry::getDetails).containsExactly(details);
    }

    @Test
    void events_oneDeviceRemoved_isTheEventOfThatDevice() {
        // setup
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":1},{\"id\":2}]}");
        FleetAuditData auditData = devicesSet("{\"host_ids\":[2]}", DONE, before);

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        Map<String, Object> details = Map.of(
                "added", List.of(),
                "removed", List.of("machine-1"));
        assertThat(entries).extracting(AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(tuple("machine-1", details));
    }

    @Test
    void events_devicesOfOneCustomerChanged_namesTheDevicesAndTheCustomer() {
        // setup
        List<Machine> changedDevices =
                List.of(device("machine-3", "SRV-DB", "org-1"), device("machine-1", "LAPTOP-7F3A", "org-1"));

        // execution
        List<AuditEntry> entries = deviceAddedAndAnotherRemoved().events(MACHINES_OF_HOSTS_1_AND_3, changedDevices);

        // verifications
        Map<String, Object> details = Map.of(
                "added", List.of("machine-1"),
                "addedNames", List.of("LAPTOP-7F3A"),
                "removed", List.of("machine-3"),
                "removedNames", List.of("SRV-DB"));
        assertThat(entries).extracting(AuditEntry::getDeviceId, AuditEntry::getOrganizationId, AuditEntry::getDetails)
                .containsExactly(tuple(null, "org-1", details));
    }

    @Test
    void events_devicesOfTwoCustomersChanged_namesNoCustomer() {
        // setup
        List<Machine> changedDevices =
                List.of(device("machine-1", "LAPTOP-7F3A", "org-1"), device("machine-3", "SRV-DB", "org-2"));

        // execution
        List<AuditEntry> entries = deviceAddedAndAnotherRemoved().events(MACHINES_OF_HOSTS_1_AND_3, changedDevices);

        // verifications
        assertThat(entries).extracting(AuditEntry::getOrganizationId).containsOnlyNulls();
    }

    @Test
    void events_oneOfTheChangedDevicesUnknown_keepsItsFleetIdAndTheCustomerOfTheOther() {
        // setup
        List<Machine> changedDevices = List.of(device("machine-1", "LAPTOP-7F3A", "org-1"));

        // execution
        List<AuditEntry> entries = deviceAddedAndAnotherRemoved().events(MACHINE_OF_HOST_1, changedDevices);

        // verifications
        assertThat(entries).singleElement().returns("org-1", AuditEntry::getOrganizationId)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("addedNames", List.of("LAPTOP-7F3A"))
                .containsEntry("removed", List.of("3")).containsEntry("removedNames", List.of("3"));
    }

    @Test
    void events_sameDevicesSetAgain_isNoEvent() {
        // setup
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":2},{\"id\":1}]}");
        FleetAuditData auditData = devicesSet("{\"host_ids\":[1,2]}", DONE, before);

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        assertThat(entries).isEmpty();
    }

    @Test
    void events_devicesSetFailed_namesTheChosenDevices() {
        // setup
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":1}]}");
        FleetAuditData auditData = devicesSet("{\"host_ids\":[1]}", ToolAnswer.NONE, before);

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        assertThat(entries).extracting(AuditEntry::getOutcome, AuditEntry::getDetails)
                .containsExactly(tuple(FAILURE, Map.of("machineIds", List.of("machine-1"))));
    }

    @Test
    void events_devicesSetOnAPolicyNotReadBefore_namesTheChosenDevices() {
        // setup
        FleetAuditData auditData = devicesSet("{\"host_ids\":[1]}", DONE, NOT_READ);

        // execution
        List<AuditEntry> entries = auditData.events(MACHINE_OF_HOST_1, List.of());

        // verifications
        assertThat(entries).extracting(AuditEntry::getOutcome, AuditEntry::getDetails)
                .containsExactly(tuple(SUCCESS, Map.of("machineIds", List.of("machine-1"))));
    }

    @Test
    void events_savedQueryRunOnDevicesAndALabel_isOneEventPerDeviceWithTheSavedQueryAndTheLabel() {
        // setup
        JsonNode request = json("""
                {"query":"SELECT typed","query_id":5,"selected":{"hosts":[1,2],"labels":[6]}}""");
        Map<FleetRecordId, JsonNode> fleetRecordsBeforeChange = Map.of(
                new FleetRecordId(Subject.QUERY, "5"), json("{\"name\":\"Uptime\",\"query\":\"SELECT saved\"}"),
                new FleetRecordId(Subject.LABEL, "6"), json("{\"name\":\"All Hosts\",\"query\":\"select 1;\"}"));
        FleetAuditData auditData = new FleetAuditData(LIVE_QUERY_RUN, null, request, DONE, fleetRecordsBeforeChange);
        Map<String, String> machineIdByHostId = Map.of(
                "1", "machine-1",
                "2", "machine-2");

        // execution
        List<AuditEntry> entries = auditData.events(machineIdByHostId, List.of());

        // verifications
        Map<String, Object> details = Map.of(
                "name", "Uptime",
                "query", "SELECT saved",
                "label", List.of("All Hosts"));
        assertThat(entries).extracting(AuditEntry::getDeviceId, AuditEntry::getDetails)
                .containsExactly(tuple("machine-1", details), tuple("machine-2", details));
    }

    @Test
    void events_liveQueryOnLabels_isOneEventWithTheirNames() {
        // setup
        JsonNode request = json("{\"query\":\"SELECT typed\",\"selected\":{\"labels\":[6,8]}}");
        Map<FleetRecordId, JsonNode> fleetRecordsBeforeChange = Map.of(
                new FleetRecordId(Subject.LABEL, "6"), json("{\"name\":\"All Hosts\",\"query\":\"select 1;\"}"));
        FleetAuditData auditData = new FleetAuditData(LIVE_QUERY_RUN, null, request, DONE, fleetRecordsBeforeChange);

        // execution
        List<AuditEntry> entries = auditData.events(Map.of(), List.of());

        // verifications
        assertThat(entries).singleElement().returns(null, AuditEntry::getDeviceId)
                .extracting(AuditEntry::getDetails, MAP).containsEntry("query", "SELECT typed")
                .containsEntry("label", List.of("All Hosts", "8"));
    }

    private static FleetAuditData labelCreatedWithHostnames() {
        JsonNode request = json("{\"name\":\"Lab\",\"hosts\":[\"LAPTOP-7F3A\",\"UNKNOWN\"]}");
        ToolAnswer answer =
                new ToolAnswer(200, "{\"label\":{\"id\":42,\"name\":\"Lab\",\"host_ids\":[1]}}");
        return new FleetAuditData(LABEL_CREATE, null, request, answer, Map.of());
    }

    private static FleetAuditData policyUpdate(JsonNode request, ToolAnswer answer, JsonNode before) {
        return new FleetAuditData(POLICY_UPDATE, "7", request, answer, Map.of(POLICY_7, before));
    }

    private static FleetAuditData queryUpdate(String request, String saved, String before) {
        ToolAnswer answer = new ToolAnswer(200, "{\"query\":" + saved + "}");
        Map<FleetRecordId, JsonNode> fleetRecordsBeforeChange =
                Map.of(new FleetRecordId(Subject.QUERY, "7"), json(before));
        return new FleetAuditData(QUERY_UPDATE, "7", json(request), answer, fleetRecordsBeforeChange);
    }

    private static FleetAuditData labelDeleted(String before) {
        Map<FleetRecordId, JsonNode> fleetRecordsBeforeChange =
                Map.of(new FleetRecordId(Subject.LABEL, "7"), json(before));
        return new FleetAuditData(LABEL_DELETE, "7", json("{}"), DONE, fleetRecordsBeforeChange);
    }

    private static FleetAuditData devicesSet(String request, ToolAnswer answer, JsonNode before) {
        return new FleetAuditData(POLICY_DEVICES_SET, "7", json(request), answer, Map.of(POLICY_7, before));
    }

    private static FleetAuditData deviceAddedAndAnotherRemoved() {
        return deviceReplaced(POLICY_DEVICES_SET, Subject.POLICY);
    }

    private static FleetAuditData deviceReplaced(Operation operation, Subject subject) {
        JsonNode before = json("{\"name\":\"Firewall on\",\"hosts_include_any\":[{\"id\":2},{\"id\":3}]}");
        Map<FleetRecordId, JsonNode> fleetRecordsBeforeChange = Map.of(new FleetRecordId(subject, "7"), before);
        return new FleetAuditData(operation, "7", json("{\"host_ids\":[1,2]}"), DONE, fleetRecordsBeforeChange);
    }

    private static Machine device(String machineId, String hostname, String organizationId) {
        Machine device = new Machine();
        device.setMachineId(machineId);
        device.setHostname(hostname);
        device.setOrganizationId(organizationId);
        return device;
    }

    private static ToolAnswer policyAnswer(String policy) {
        return new ToolAnswer(200, "{\"policy\":" + policy + "}");
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }
}
