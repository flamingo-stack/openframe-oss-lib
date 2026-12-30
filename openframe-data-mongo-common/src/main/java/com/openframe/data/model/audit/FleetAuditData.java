package com.openframe.data.model.audit;

import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOriginTool;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.device.Machine;
import com.openframe.data.model.audit.FleetProxyCall.FleetRecordId;
import com.openframe.data.model.audit.FleetProxyCall.Operation;
import com.openframe.data.model.audit.FleetProxyCall.Subject;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditDetailKey.ADDED;
import static com.openframe.data.document.audit.AuditDetailKey.ADDED_NAMES;
import static com.openframe.data.document.audit.AuditDetailKey.DESCRIPTION;
import static com.openframe.data.document.audit.AuditDetailKey.DEVICE_COUNT;
import static com.openframe.data.document.audit.AuditDetailKey.FIELDS;
import static com.openframe.data.document.audit.AuditDetailKey.INTERVAL_SECONDS;
import static com.openframe.data.document.audit.AuditDetailKey.LABEL;
import static com.openframe.data.document.audit.AuditDetailKey.MACHINE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.NAME;
import static com.openframe.data.document.audit.AuditDetailKey.PLATFORM;
import static com.openframe.data.document.audit.AuditDetailKey.QUERY;
import static com.openframe.data.document.audit.AuditDetailKey.REMOVED;
import static com.openframe.data.document.audit.AuditDetailKey.REMOVED_NAMES;
import static com.openframe.data.document.audit.AuditDetailKey.TOOL_NODE_ID;
import static com.openframe.data.model.audit.FleetProxyCall.idsOf;
import static com.openframe.data.model.audit.FleetProxyCall.policyIds;
import static com.openframe.data.model.audit.FleetProxyCall.selectedIds;

/**
 * A container for data from three places: the request ({@link FleetProxyCall}), the Fleet record we read before the
 * change, and Fleet's answer ({@link ToolAnswer}). We use it to assemble the audit events.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FleetAuditData {

    private static final String NAME_FIELD = "name";
    private static final String QUERY_FIELD = "query";
    private static final String INTERVAL_FIELD = "interval";

    private final Operation operation;
    private final String pathId;
    private final JsonNode request;
    private final ToolAnswer answer;
    private final Map<FleetRecordId, JsonNode> fleetRecordsBeforeChange;

    public List<String> hostIds() {
        return switch (operation) {
            case HOST_SYNC -> List.of(pathId);
            case LABEL_CREATE -> hostIdsOf(createdOrRequestedRecord());
            case LIVE_QUERY_RUN -> requestedHostIds();
            case POLICY_DEVICES_SET, QUERY_DEVICES_SET ->
                    changeIsKnown() ? hostsChange().allHostIds() : requestedHostIds();
            case POLICY_DELETE, LABEL_DELETE, QUERY_DELETE -> hostIdsBeforeDelete();
            case POLICY_CREATE, POLICY_UPDATE, QUERY_CREATE, QUERY_UPDATE -> List.of();
        };
    }

    private static List<String> hostIdsOf(JsonNode fleetRecord) {
        Stream<JsonNode> idsOfLabel = fleetRecord.path("host_ids").valueStream();
        Stream<JsonNode> idsOfPolicyOrQuery =
                fleetRecord.path("hosts_include_any").valueStream().map(host -> host.path("id"));
        return idsOf(Stream.concat(idsOfLabel, idsOfPolicyOrQuery));
    }

    /** Returns the record Fleet created. If Fleet refused, returns the record from the request. */
    private JsonNode createdOrRequestedRecord() {
        JsonNode created = recordInAnswer();
        return created.isObject() ? created : request;
    }

    private JsonNode recordInAnswer() {
        return answer.getJson().path(operation.getSubject().getField());
    }

    private List<String> requestedHostIds() {
        return operation == Operation.LIVE_QUERY_RUN
                ? selectedIds(request, "hosts")
                : idsOf(request.path("host_ids").valueStream());
    }

    private boolean changeIsKnown() {
        return succeeded() && fleetRecordBeforeChange(pathId).isObject();
    }

    private boolean succeeded() {
        return answer.outcome() == AuditOutcome.SUCCESS;
    }

    private JsonNode fleetRecordBeforeChange(String id) {
        return fleetRecordOf(operation.getSubject(), id);
    }

    private JsonNode fleetRecordOf(Subject subject, String id) {
        return fleetRecordsBeforeChange.getOrDefault(new FleetRecordId(subject, id), MissingNode.getInstance());
    }

    private HostsChange hostsChange() {
        List<String> hostIdsBefore = hostIdsOf(fleetRecordBeforeChange(pathId));
        List<String> hostIdsAfter = requestedHostIds();
        List<String> added = subtract(hostIdsAfter, hostIdsBefore);
        List<String> removed = subtract(hostIdsBefore, hostIdsAfter);
        return new HostsChange(added, removed);
    }

    private static List<String> subtract(List<String> hostIds, List<String> hostIdsToSubtract) {
        Set<String> idsToSubtract = Set.copyOf(hostIdsToSubtract);
        return hostIds.stream().filter(Predicate.not(idsToSubtract::contains)).toList();
    }

    private record HostsChange(List<String> added, List<String> removed) {

        private List<String> allHostIds() {
            return Stream.of(added, removed).flatMap(Collection::stream).toList();
        }
    }

    private List<String> hostIdsBeforeDelete() {
        return fleetRecordsBeforeChange.values().stream()
                .map(FleetAuditData::hostIdsOf)
                .flatMap(Collection::stream)
                .distinct()
                .toList();
    }

    public boolean hasSeveralChangedDevices() {
        boolean setsDevices = operation == Operation.POLICY_DEVICES_SET || operation == Operation.QUERY_DEVICES_SET;
        return setsDevices && changeIsKnown() && hostsChange().allHostIds().size() > 1;
    }

    public List<AuditEntry> events(Map<String, String> machineIdByHostId, List<Machine> changedDevices) {
        return switch (operation) {
            case HOST_SYNC -> List.of(deviceEvent(pathId, Map.of(), machineIdByHostId));
            case POLICY_CREATE, LABEL_CREATE, QUERY_CREATE -> List.of(creationEvent(machineIdByHostId));
            case POLICY_UPDATE, QUERY_UPDATE -> modificationEvents();
            case POLICY_DELETE -> policyDeletionEvents(machineIdByHostId);
            case LABEL_DELETE, QUERY_DELETE -> List.of(deletionEvent(pathId, machineIdByHostId));
            case POLICY_DEVICES_SET, QUERY_DEVICES_SET -> devicesSetEvents(machineIdByHostId, changedDevices);
            case LIVE_QUERY_RUN -> liveQueryEvents(machineIdByHostId);
        };
    }

    private AuditEntry deviceEvent(String hostId, Map<String, Object> details, Map<String, String> machineIdByHostId) {
        String machineId = machineIdByHostId.get(hostId);
        Map<String, Object> deviceDetails = new HashMap<>(details);
        if (machineId == null) {
            deviceDetails.put(TOOL_NODE_ID.getKey(), hostId);
        }
        return fleetEvent()
                .targetId(machineId)
                .deviceId(machineId)
                .details(deviceDetails)
                .build();
    }

    private AuditEntry.AuditEntryBuilder fleetEvent() {
        return AuditEntry.builder()
                .action(operation.getAction())
                .outcome(answer.outcome())
                .reason(answer.reason())
                .originTool(AuditOriginTool.FLEET);
    }

    private AuditEntry creationEvent(Map<String, String> machineIdByHostId) {
        JsonNode fleetRecord = createdOrRequestedRecord();
        Map<String, Object> details = detailsOf(fleetRecord);
        if (operation == Operation.LABEL_CREATE) {
            details.put(MACHINE_IDS.getKey(), labelDevices(fleetRecord, machineIdByHostId));
        }
        return fleetEvent()
                .targetId(recordInAnswer().path("id").asString(null))
                .targetName(nameOf(fleetRecord))
                .details(details)
                .build();
    }

    private Map<String, Object> detailsOf(JsonNode fleetRecord) {
        Map<String, Object> details = new HashMap<>();
        details.put(QUERY.getKey(), plainValueOf(fleetRecord, QUERY_FIELD));
        details.put(DESCRIPTION.getKey(), plainValueOf(fleetRecord, "description"));
        details.put(PLATFORM.getKey(), plainValueOf(fleetRecord, "platform"));
        details.put(INTERVAL_SECONDS.getKey(), plainValueOf(fleetRecord, INTERVAL_FIELD));
        details.put(FIELDS.getKey(), request.propertyNames());
        return details;
    }

    private static Object plainValueOf(JsonNode fleetRecord, String field) {
        JsonNode value = fleetRecord.path(field);
        return switch (value.getNodeType()) {
            case NULL, MISSING -> null;
            case STRING -> value.stringValue().isEmpty() ? null : value.stringValue();
            case NUMBER -> value.numberValue();
            case BOOLEAN -> value.booleanValue();
            default -> value.toString();
        };
    }

    private static List<String> labelDevices(JsonNode label, Map<String, String> machineIdByHostId) {
        List<String> machineIds = valuesOrIds(hostIdsOf(label), machineIdByHostId);
        Stream<String> requestedHostNames = label.path("hosts").valueStream()
                .filter(JsonNode::isString)
                .map(JsonNode::stringValue);
        return Stream.concat(machineIds.stream(), requestedHostNames).toList();
    }

    private static List<String> valuesOrIds(List<String> ids, Map<String, String> valueById) {
        return ids.stream()
                .map(id -> valueById.getOrDefault(id, id))
                .toList();
    }

    private static String nameOf(JsonNode fleetRecord) {
        return fleetRecord.path(NAME_FIELD).stringValue(null);
    }

    private List<AuditEntry> modificationEvents() {
        JsonNode before = fleetRecordBeforeChange(pathId);
        JsonNode after = recordInAnswer();
        String name = after.path(NAME_FIELD).stringValue(nameOf(before));
        if (!changeIsKnown()) {
            Map<String, Object> details = detailsOf(request);
            details.put(NAME.getKey(), nameOf(request));
            AuditEntry entry = changedRecordEvent(name)
                    .details(details)
                    .build();
            return List.of(entry);
        }
        Map<String, AuditChange> changes = changesBetween(before, after);
        if (changes.isEmpty()) {
            return List.of();
        }
        AuditEntry entry = changedRecordEvent(name)
                .changes(changes)
                .build();
        return List.of(entry);
    }

    private AuditEntry.AuditEntryBuilder changedRecordEvent(String name) {
        return fleetEvent()
                .targetId(pathId)
                .targetName(name);
    }

    private Map<String, AuditChange> changesBetween(JsonNode before, JsonNode after) {
        Map<String, AuditChange> changes = new LinkedHashMap<>();
        request.propertyNames().forEach(field -> addChange(changes, field, before, after));
        return changes;
    }

    private void addChange(Map<String, AuditChange> changes, String field, JsonNode before, JsonNode after) {
        Object valueBefore = plainValueOf(before, field);
        Object valueAfter = plainValueOf(after, field);
        if (!Objects.equals(valueBefore, valueAfter)) {
            String storedField = field.equals(INTERVAL_FIELD) ? INTERVAL_SECONDS.getKey() : field;
            changes.put(storedField, new AuditChange(valueBefore, valueAfter));
        }
    }

    private List<AuditEntry> policyDeletionEvents(Map<String, String> machineIdByHostId) {
        List<String> ids = policyIds(request);
        if (ids.isEmpty()) {
            return succeeded() ? List.of() : List.of(fleetEvent().build());
        }
        return ids.stream().map(id -> deletionEvent(id, machineIdByHostId)).toList();
    }

    private AuditEntry deletionEvent(String id, Map<String, String> machineIdByHostId) {
        JsonNode before = fleetRecordBeforeChange(id);
        List<String> machineIds = valuesOrIds(hostIdsOf(before), machineIdByHostId);
        Map<String, Object> details = new HashMap<>();
        details.put(QUERY.getKey(), plainValueOf(before, QUERY_FIELD));
        details.put(MACHINE_IDS.getKey(), machineIds);
        details.put(DEVICE_COUNT.getKey(), plainValueOf(before, "host_count"));
        return fleetEvent()
                .targetId(id)
                .targetName(nameOf(before))
                .details(details)
                .build();
    }

    private List<AuditEntry> devicesSetEvents(Map<String, String> machineIdByHostId, List<Machine> changedDevices) {
        if (!changeIsKnown()) {
            return List.of(requestedDevicesEvent(machineIdByHostId));
        }
        HostsChange change = hostsChange();
        boolean nothingChanged = change.allHostIds().isEmpty();
        return nothingChanged ? List.of() : List.of(changedDevicesEvent(change, machineIdByHostId, changedDevices));
    }

    private AuditEntry requestedDevicesEvent(Map<String, String> machineIdByHostId) {
        String name = nameOf(fleetRecordBeforeChange(pathId));
        List<String> machineIds = valuesOrIds(requestedHostIds(), machineIdByHostId);
        return changedRecordEvent(name)
                .details(Map.of(MACHINE_IDS.getKey(), machineIds))
                .build();
    }

    private AuditEntry changedDevicesEvent(HostsChange change, Map<String, String> machineIdByHostId,
                                           List<Machine> changedDevices) {
        String name = nameOf(fleetRecordBeforeChange(pathId));
        List<String> added = valuesOrIds(change.added(), machineIdByHostId);
        List<String> removed = valuesOrIds(change.removed(), machineIdByHostId);
        Map<String, Object> details = new HashMap<>();
        details.put(ADDED.getKey(), added);
        details.put(REMOVED.getKey(), removed);
        List<String> changedHostIds = change.allHostIds();
        if (changedHostIds.size() == 1) {
            String machineId = machineIdByHostId.get(changedHostIds.getFirst());
            return changedRecordEvent(name)
                    .deviceId(machineId)
                    .details(details)
                    .build();
        }
        Map<String, String> nameByMachineId = nameByMachineId(changedDevices);
        details.put(ADDED_NAMES.getKey(), valuesOrIds(added, nameByMachineId));
        details.put(REMOVED_NAMES.getKey(), valuesOrIds(removed, nameByMachineId));
        String organizationId = commonOrganizationOf(changedDevices);
        return changedRecordEvent(name)
                .organizationId(organizationId)
                .details(details)
                .build();
    }

    private static Map<String, String> nameByMachineId(List<Machine> devices) {
        Map<String, String> nameByMachineId = new HashMap<>();
        devices.forEach(device -> nameByMachineId.put(device.getMachineId(), device.deviceName()));
        return nameByMachineId;
    }

    private static String commonOrganizationOf(List<Machine> devices) {
        Set<String> organizationIds = devices.stream().map(Machine::getOrganizationId).collect(Collectors.toSet());
        return organizationIds.size() == 1 ? organizationIds.iterator().next() : null;
    }

    private List<AuditEntry> liveQueryEvents(Map<String, String> machineIdByHostId) {
        JsonNode savedQuery = savedQuery();
        String typedText = request.path(QUERY_FIELD).stringValue(null);
        List<String> labels = selectedIds(request, "labels").stream().map(this::labelName).toList();
        Map<String, Object> details = new HashMap<>();
        details.put(NAME.getKey(), nameOf(savedQuery));
        details.put(QUERY.getKey(), savedQuery.path(QUERY_FIELD).stringValue(typedText));
        details.put(LABEL.getKey(), labels);
        List<String> hostIds = requestedHostIds();
        if (hostIds.isEmpty()) {
            AuditEntry entry = fleetEvent()
                    .details(details)
                    .build();
            return List.of(entry);
        }
        return hostIds.stream()
                .map(hostId -> deviceEvent(hostId, details, machineIdByHostId))
                .toList();
    }

    private JsonNode savedQuery() {
        return fleetRecordsBeforeChange.entrySet().stream()
                .filter(entry -> entry.getKey().subject() == Subject.QUERY)
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseGet(MissingNode::getInstance);
    }

    private String labelName(String id) {
        return fleetRecordOf(Subject.LABEL, id).path(NAME_FIELD).stringValue(id);
    }
}
