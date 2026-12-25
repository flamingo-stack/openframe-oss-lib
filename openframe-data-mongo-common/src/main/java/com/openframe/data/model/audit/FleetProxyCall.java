package com.openframe.data.model.audit;

import com.openframe.data.document.audit.AuditAction;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.DEVICE_LIVE_QUERY_REQUEST;
import static com.openframe.data.document.audit.AuditAction.FLEET_HOST_SYNC_REQUEST;
import static com.openframe.data.document.audit.AuditAction.FLEET_LABEL_CREATE;
import static com.openframe.data.document.audit.AuditAction.FLEET_LABEL_DELETE;
import static com.openframe.data.document.audit.AuditAction.FLEET_POLICY_CREATE;
import static com.openframe.data.document.audit.AuditAction.FLEET_POLICY_DELETE;
import static com.openframe.data.document.audit.AuditAction.FLEET_POLICY_DEVICES_SET;
import static com.openframe.data.document.audit.AuditAction.FLEET_POLICY_UPDATE;
import static com.openframe.data.document.audit.AuditAction.FLEET_QUERY_CREATE;
import static com.openframe.data.document.audit.AuditAction.FLEET_QUERY_DELETE;
import static com.openframe.data.document.audit.AuditAction.FLEET_QUERY_DEVICES_SET;
import static com.openframe.data.document.audit.AuditAction.FLEET_QUERY_UPDATE;

@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public class FleetProxyCall {

    private final Operation operation;
    private final String apiVersion;
    private final String pathId;
    private final JsonNode request;

    public static Optional<FleetProxyCall> of(String method, String toolPath, String body) {
        String decodedPath = StringUtils.uriDecode(toolPath, StandardCharsets.UTF_8);
        return Arrays.stream(Operation.values())
                .filter(operation -> operation.method.equalsIgnoreCase(method))
                .flatMap(operation -> callOf(operation, decodedPath, body))
                .findFirst();
    }

    private static Stream<FleetProxyCall> callOf(Operation operation, String toolPath, String body) {
        Matcher path = operation.path.matcher(toolPath);
        if (!path.matches()) {
            return Stream.empty();
        }
        String pathId = path.groupCount() > 1 ? path.group(2) : null;
        JsonNode request = withLowercaseNames(ToolAnswer.jsonOf(body));
        return Stream.of(new FleetProxyCall(operation, path.group(1), pathId, request));
    }

    private static JsonNode withLowercaseNames(JsonNode node) {
        if (!node.isObject()) {
            return node;
        }
        ObjectNode renamed = JsonNodeFactory.instance.objectNode();
        node.forEachEntry((name, value) -> renamed.set(name.toLowerCase(Locale.ROOT), withLowercaseNames(value)));
        return renamed;
    }

    public List<String> pathsToReadBefore() {
        return recordsToReadBefore().stream().map(this::pathOf).toList();
    }

    private List<FleetRecord> recordsToReadBefore() {
        return switch (operation) {
            case POLICY_UPDATE, QUERY_UPDATE, LABEL_DELETE, QUERY_DELETE, POLICY_DEVICES_SET, QUERY_DEVICES_SET ->
                    List.of(new FleetRecord(operation.subject, pathId));
            case POLICY_DELETE -> policiesToDelete();
            case LIVE_QUERY_RUN -> liveQueryRecords();
            case HOST_SYNC, POLICY_CREATE, LABEL_CREATE, QUERY_CREATE -> List.of();
        };
    }

    private List<FleetRecord> policiesToDelete() {
        List<String> policyIds = idsOf(request.path("ids").valueStream());
        return recordsOf(Subject.POLICY, policyIds);
    }

    static List<String> idsOf(Stream<JsonNode> values) {
        return values.filter(JsonNode::isIntegralNumber)
                .map(JsonNode::asString)
                .distinct()
                .toList();
    }

    private static List<FleetRecord> recordsOf(Subject subject, List<String> ids) {
        return ids.stream().map(id -> new FleetRecord(subject, id)).toList();
    }

    private List<FleetRecord> liveQueryRecords() {
        List<String> savedQueryId = idsOf(Stream.of(request.path("query_id"), request.path("report_id")));
        List<FleetRecord> savedQuery = recordsOf(Subject.QUERY, savedQueryId);
        List<FleetRecord> labels = recordsOf(Subject.LABEL, selectedIds(request, "labels"));
        return Stream.of(savedQuery, labels).flatMap(Collection::stream).toList();
    }

    static List<String> selectedIds(JsonNode request, String field) {
        return idsOf(request.path("selected").path(field).valueStream());
    }

    private String pathOf(FleetRecord fleetRecord) {
        return "/api/%s/fleet/%s/%s".formatted(apiVersion, fleetRecord.subject().collection, fleetRecord.id());
    }

    public FleetCallResult finished(ToolAnswer answer, Map<String, String> bodyBeforeByPath) {
        Map<FleetRecord, JsonNode> beforeByRecord = new HashMap<>();
        recordsToReadBefore().forEach(fleetRecord -> addBefore(beforeByRecord, fleetRecord, bodyBeforeByPath));
        return new FleetCallResult(operation, pathId, request, answer, beforeByRecord);
    }

    private void addBefore(Map<FleetRecord, JsonNode> beforeByRecord, FleetRecord fleetRecord,
                           Map<String, String> bodyBeforeByPath) {
        String bodyBefore = bodyBeforeByPath.get(pathOf(fleetRecord));
        JsonNode before = ToolAnswer.jsonOf(bodyBefore).path(fleetRecord.subject().field);
        if (before.isObject()) {
            beforeByRecord.put(fleetRecord, before);
        }
    }

    record FleetRecord(Subject subject, String id) {
    }

    @RequiredArgsConstructor
    enum Subject {
        POLICY("policies", "policy"),
        QUERY("queries", "query"),
        LABEL("labels", "label"),
        HOST("hosts", "host");

        private final String collection;
        @Getter
        private final String field;
    }

    enum Operation {
        HOST_SYNC("POST", "hosts/(\\d+)/refetch", FLEET_HOST_SYNC_REQUEST, Subject.HOST),
        POLICY_CREATE("POST", "policies", FLEET_POLICY_CREATE, Subject.POLICY),
        POLICY_UPDATE("PATCH", "policies/(\\d+)", FLEET_POLICY_UPDATE, Subject.POLICY),
        POLICY_DELETE("POST", "policies/delete", FLEET_POLICY_DELETE, Subject.POLICY),
        POLICY_DEVICES_SET("PUT", "policies/(\\d+)/hosts", FLEET_POLICY_DEVICES_SET, Subject.POLICY),
        LABEL_CREATE("POST", "labels", FLEET_LABEL_CREATE, Subject.LABEL),
        LABEL_DELETE("DELETE", "labels/id/(\\d+)", FLEET_LABEL_DELETE, Subject.LABEL),
        QUERY_CREATE("POST", "queries", FLEET_QUERY_CREATE, Subject.QUERY),
        LIVE_QUERY_RUN("POST", "queries/run", DEVICE_LIVE_QUERY_REQUEST, Subject.QUERY),
        QUERY_UPDATE("PATCH", "queries/(\\d+)", FLEET_QUERY_UPDATE, Subject.QUERY),
        QUERY_DELETE("DELETE", "queries/id/(\\d+)", FLEET_QUERY_DELETE, Subject.QUERY),
        QUERY_DEVICES_SET("PUT", "queries/(\\d+)/hosts", FLEET_QUERY_DEVICES_SET, Subject.QUERY);

        private final String method;
        private final Pattern path;
        @Getter
        private final AuditAction action;
        @Getter
        private final Subject subject;

        Operation(String method, String restOfPath, AuditAction action, Subject subject) {
            this.method = method;
            this.path = Pattern.compile("/api/([\\w.-]+)/fleet/" + restOfPath);
            this.action = action;
            this.subject = subject;
        }
    }
}
