package com.openframe.data.model.audit;

import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.model.audit.FleetProxyCall.FleetRecord;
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
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditDetailKey.ADDED;
import static com.openframe.data.document.audit.AuditDetailKey.DESCRIPTION;
import static com.openframe.data.document.audit.AuditDetailKey.FIELDS;
import static com.openframe.data.document.audit.AuditDetailKey.INTERVAL_SECONDS;
import static com.openframe.data.document.audit.AuditDetailKey.LABEL;
import static com.openframe.data.document.audit.AuditDetailKey.MACHINE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.NAME;
import static com.openframe.data.document.audit.AuditDetailKey.PLATFORM;
import static com.openframe.data.document.audit.AuditDetailKey.QUERY;
import static com.openframe.data.document.audit.AuditDetailKey.REMOVED;
import static com.openframe.data.document.audit.AuditDetailKey.TOOL_NODE_ID;
import static com.openframe.data.model.audit.FleetProxyCall.idsOf;
import static com.openframe.data.model.audit.FleetProxyCall.selectedIds;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FleetCallResult {

    private static final String NAME_FIELD = "name";
    private static final String QUERY_FIELD = "query";

    private final Operation operation;
    private final String pathId;
    private final JsonNode request;
    private final ToolAnswer answer;
    private final Map<FleetRecord, JsonNode> beforeByRecord;

    public List<String> hostIds() {
        return switch (operation) {
            case HOST_SYNC -> List.of(pathId);
            case LABEL_CREATE -> askedHostIds();
            case POLICY_DEVICES_SET, QUERY_DEVICES_SET ->
                    Stream.of(askedHostIds(), hostIdsBefore()).flatMap(Collection::stream).distinct().toList();
            case LIVE_QUERY_RUN -> selectedHostIds();
            case POLICY_CREATE, POLICY_UPDATE, POLICY_DELETE, LABEL_DELETE, QUERY_CREATE, QUERY_UPDATE, QUERY_DELETE ->
                    List.of();
        };
    }

    private List<String> askedHostIds() {
        return idsOf(request.path("host_ids").valueStream());
    }

    private List<String> hostIdsBefore() {
        Stream<JsonNode> ids = before(pathId).path("hosts_include_any").valueStream().map(host -> host.path("id"));
        return idsOf(ids);
    }

    private JsonNode before(String id) {
        return before(operation.getSubject(), id);
    }

    private JsonNode before(Subject subject, String id) {
        return beforeByRecord.getOrDefault(new FleetRecord(subject, id), MissingNode.getInstance());
    }

    private List<String> selectedHostIds() {
        return selectedIds(request, "hosts");
    }

    public List<AuditEntry> entries(Map<String, String> machineIdByHostId) {
        return switch (operation) {
            case HOST_SYNC -> List.of(deviceEntry(pathId, Map.of(), machineIdByHostId));
            case POLICY_CREATE, LABEL_CREATE, QUERY_CREATE -> List.of(createEntry(machineIdByHostId));
            case POLICY_UPDATE, QUERY_UPDATE -> updateEntries();
            case POLICY_DELETE -> policyDeleteEntries();
            case LABEL_DELETE, QUERY_DELETE -> List.of(deleteEntry(pathId));
            case POLICY_DEVICES_SET, QUERY_DEVICES_SET -> devicesSetEntries(machineIdByHostId);
            case LIVE_QUERY_RUN -> liveQueryEntries(machineIdByHostId);
        };
    }

    private AuditEntry deviceEntry(String hostId, Map<String, Object> details, Map<String, String> machineIdByHostId) {
        String machineId = machineIdByHostId.get(hostId);
        Map<String, Object> deviceDetails = new HashMap<>(details);
        if (machineId == null) {
            deviceDetails.put(TOOL_NODE_ID.getKey(), hostId);
        }
        return entryWith(deviceDetails).targetId(machineId).deviceId(machineId).build();
    }

    private AuditEntry.AuditEntryBuilder entryWith(Map<String, Object> details) {
        return AuditEntry.builder()
                .action(operation.getAction())
                .outcome(answer.outcome())
                .reason(answer.reason())
                .details(details);
    }

    private AuditEntry createEntry(Map<String, String> machineIdByHostId) {
        JsonNode created = answered();
        JsonNode createdId = created.path("id");
        Map<String, Object> details = detailsOf(created.isObject() ? created : request);
        details.put(FIELDS.getKey(), List.copyOf(request.propertyNames()));
        if (operation == Operation.LABEL_CREATE) {
            details.put(MACHINE_IDS.getKey(), labelDevices(machineIdByHostId));
        }
        return entryWith(details)
                .targetId(createdId.isIntegralNumber() ? createdId.asString() : null)
                .targetName(nameOf(created, request))
                .build();
    }

    private JsonNode answered() {
        return answer.json().path(operation.getSubject().getField());
    }

    private static Map<String, Object> detailsOf(JsonNode fleetRecord) {
        Map<String, Object> details = new HashMap<>();
        details.put(QUERY.getKey(), fleetRecord.path(QUERY_FIELD).stringValue(null));
        details.put(DESCRIPTION.getKey(), fleetRecord.path("description").stringValue(null));
        details.put(PLATFORM.getKey(), fleetRecord.path("platform").stringValue(null));
        details.put(INTERVAL_SECONDS.getKey(), plainValueOf(fleetRecord.path("interval")));
        return details;
    }

    private List<String> labelDevices(Map<String, String> machineIdByHostId) {
        List<String> machineIds = machineIdsOf(askedHostIds(), machineIdByHostId);
        Stream<String> hostNames = request.path("hosts").valueStream()
                .filter(JsonNode::isString)
                .map(JsonNode::stringValue);
        return Stream.concat(machineIds.stream(), hostNames).toList();
    }

    private static List<String> machineIdsOf(List<String> hostIds, Map<String, String> machineIdByHostId) {
        return hostIds.stream()
                .map(hostId -> machineIdByHostId.getOrDefault(hostId, hostId))
                .toList();
    }

    private static String nameOf(JsonNode first, JsonNode second) {
        String secondName = second.path(NAME_FIELD).stringValue(null);
        return first.path(NAME_FIELD).stringValue(secondName);
    }

    private List<AuditEntry> updateEntries() {
        JsonNode before = before(pathId);
        JsonNode after = answered();
        String name = nameOf(before, after);
        if (!succeeded() || !before.isObject() || !after.isObject()) {
            Map<String, Object> details = detailsOf(request);
            details.put(NAME.getKey(), request.path(NAME_FIELD).stringValue(null));
            details.put(FIELDS.getKey(), List.copyOf(request.propertyNames()));
            return List.of(pathEntry(name, details).build());
        }
        Map<String, AuditChange> changes = changesBetween(before, after);
        if (changes.isEmpty()) {
            return List.of();
        }
        AuditEntry updated = pathEntry(name, null).changes(changes).build();
        return List.of(updated);
    }

    private AuditEntry.AuditEntryBuilder pathEntry(String name, Map<String, Object> details) {
        return entryWith(details).targetId(pathId).targetName(name);
    }

    private boolean succeeded() {
        return answer.outcome() == AuditOutcome.SUCCESS;
    }

    private Map<String, AuditChange> changesBetween(JsonNode before, JsonNode after) {
        Map<String, AuditChange> changes = new LinkedHashMap<>();
        request.propertyNames().forEach(field -> addChange(changes, field, before, after));
        return changes;
    }

    private void addChange(Map<String, AuditChange> changes, String field, JsonNode before, JsonNode after) {
        Object valueBefore = plainValueOf(before.path(field));
        Object valueAfter = plainValueOf(after.path(field));
        if (!Objects.equals(valueBefore, valueAfter)) {
            changes.put(field, new AuditChange(valueBefore, valueAfter));
        }
    }

    private static Object plainValueOf(JsonNode value) {
        boolean emptyText = value.isString() && value.stringValue().isEmpty();
        if (emptyText) {
            return null;
        }
        return switch (value.getNodeType()) {
            case NULL, MISSING -> null;
            case STRING -> value.stringValue();
            case NUMBER -> value.numberValue();
            case BOOLEAN -> value.booleanValue();
            default -> value.toString();
        };
    }

    private List<AuditEntry> policyDeleteEntries() {
        List<String> ids = idsOf(request.path("ids").valueStream());
        if (ids.isEmpty()) {
            return List.of(entryWith(null).build());
        }
        return ids.stream().map(this::deleteEntry).toList();
    }

    private AuditEntry deleteEntry(String id) {
        JsonNode before = before(id);
        Map<String, Object> details = new HashMap<>();
        if (operation.getSubject() != Subject.LABEL) {
            details.put(QUERY.getKey(), before.path(QUERY_FIELD).stringValue(null));
        }
        return entryWith(details).targetId(id).targetName(before.path(NAME_FIELD).stringValue(null)).build();
    }

    private List<AuditEntry> devicesSetEntries(Map<String, String> machineIdByHostId) {
        JsonNode before = before(pathId);
        String name = before.path(NAME_FIELD).stringValue(null);
        List<String> asked = askedHostIds();
        if (!succeeded() || !before.isObject()) {
            Map<String, Object> details = Map.of(MACHINE_IDS.getKey(), machineIdsOf(asked, machineIdByHostId));
            return List.of(pathEntry(name, details).build());
        }
        List<String> hostIdsBefore = hostIdsBefore();
        List<String> added = missingIn(hostIdsBefore, asked);
        List<String> removed = missingIn(asked, hostIdsBefore);
        if (added.isEmpty() && removed.isEmpty()) {
            return List.of();
        }
        Map<String, Object> details = Map.of(
                ADDED.getKey(), machineIdsOf(added, machineIdByHostId),
                REMOVED.getKey(), machineIdsOf(removed, machineIdByHostId));
        return List.of(pathEntry(name, details).build());
    }

    private static List<String> missingIn(List<String> known, List<String> hostIds) {
        Set<String> knownIds = Set.copyOf(known);
        return hostIds.stream().filter(Predicate.not(knownIds::contains)).toList();
    }

    private List<AuditEntry> liveQueryEntries(Map<String, String> machineIdByHostId) {
        List<String> labels = selectedIds(request, "labels").stream().map(this::labelName).toList();
        Map<String, Object> details = new HashMap<>();
        details.put(QUERY.getKey(), liveQueryText());
        details.put(LABEL.getKey(), labels);
        List<String> hostIds = selectedHostIds();
        if (hostIds.isEmpty()) {
            return List.of(entryWith(details).build());
        }
        return hostIds.stream()
                .map(hostId -> deviceEntry(hostId, details, machineIdByHostId))
                .toList();
    }

    private String labelName(String id) {
        return before(Subject.LABEL, id).path(NAME_FIELD).stringValue(id);
    }

    private String liveQueryText() {
        return beforeByRecord.keySet().stream()
                .filter(fleetRecord -> fleetRecord.subject() == Subject.QUERY)
                .findFirst()
                .map(savedQuery -> beforeByRecord.get(savedQuery).path(QUERY_FIELD).stringValue(null))
                .orElseGet(() -> request.path(QUERY_FIELD).stringValue(null));
    }
}
