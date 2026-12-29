package com.openframe.data.model.audit;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.IntegratedToolId;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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
    private final String pathId;
    private final JsonNode request;
    @Getter(value = AccessLevel.PRIVATE, lazy = true)
    private final List<FleetRead> readsBefore = findReadsBefore();

    public static Optional<FleetProxyCall> of(IntegratedTool tool, String method, String toolPath, String body) {
        boolean fleet = IntegratedToolId.FLEET_SERVER_ID.getValue().equals(tool.getKey());
        if (!fleet) {
            return Optional.empty();
        }
        String decodedPath = StringUtils.uriDecode(toolPath, StandardCharsets.UTF_8);
        return Arrays.stream(Operation.values())
                .filter(operation -> operation.method.equals(method))
                .flatMap(operation -> callOf(operation, decodedPath, body))
                .findFirst();
    }

    private static Stream<FleetProxyCall> callOf(Operation operation, String toolPath, String body) {
        Matcher path = operation.path.matcher(toolPath);
        if (!path.matches()) {
            return Stream.empty();
        }
        String pathId = path.groupCount() > 0 ? path.group(1) : null;
        JsonNode request = withLowercaseNames(ToolAnswer.jsonOf(body));
        return Stream.of(new FleetProxyCall(operation, pathId, request));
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
        return getReadsBefore().stream().map(FleetRead::path).toList();
    }

    private List<FleetRead> findReadsBefore() {
        Stream<FleetRead> reads = switch (operation) {
            case POLICY_UPDATE, QUERY_UPDATE, LABEL_DELETE, QUERY_DELETE, POLICY_DEVICES_SET, QUERY_DEVICES_SET ->
                    Stream.of(new FleetRead(operation.subject, List.of(pathId)));
            case POLICY_DELETE -> Stream.of(policiesToDelete());
            case LIVE_QUERY_RUN -> liveQueryReads();
            case HOST_SYNC, POLICY_CREATE, LABEL_CREATE, QUERY_CREATE -> Stream.empty();
        };
        return reads.filter(read -> !read.ids().isEmpty()).toList();
    }

    private FleetRead policiesToDelete() {
        return new FleetRead(Subject.POLICY, policyIds(request));
    }

    static List<String> policyIds(JsonNode request) {
        return idsOf(request.path("ids").valueStream());
    }

    static List<String> idsOf(Stream<JsonNode> values) {
        return values.filter(JsonNode::isIntegralNumber)
                .map(JsonNode::asString)
                .distinct()
                .toList();
    }

    private Stream<FleetRead> liveQueryReads() {
        Stream<JsonNode> savedQueryIds = Stream.of(request.path("query_id"), request.path("report_id"));
        FleetRead savedQueries = new FleetRead(Subject.QUERY, idsOf(savedQueryIds));
        FleetRead labels = new FleetRead(Subject.LABEL, selectedIds(request, "labels"));
        return Stream.of(savedQueries, labels);
    }

    static List<String> selectedIds(JsonNode request, String field) {
        return idsOf(request.path("selected").path(field).valueStream());
    }

    public FleetCallResult resultOf(ToolAnswer answer, Map<String, String> bodyBeforeByPath) {
        Map<FleetRecord, JsonNode> beforeByRecord = getReadsBefore().stream()
                .flatMap(read -> read.recordsIn(bodyBeforeByPath))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return new FleetCallResult(operation, pathId, request, answer, beforeByRecord);
    }

    private record FleetRead(Subject subject, List<String> ids) {

        private String path() {
            String allRecords = "/api/latest/fleet/" + subject.collection;
            return ids.size() == 1 ? allRecords + "/" + ids.getFirst() : allRecords;
        }

        private Stream<Map.Entry<FleetRecord, JsonNode>> recordsIn(Map<String, String> bodyByPath) {
            String body = bodyByPath.get(path());
            JsonNode json = ToolAnswer.jsonOf(body);
            if (ids.size() == 1) {
                FleetRecord onlyRecord = new FleetRecord(subject, ids.getFirst());
                JsonNode fields = json.path(subject.field);
                return Stream.of(Map.entry(onlyRecord, fields));
            }
            return json.path(subject.collection).valueStream()
                    .map(this::withItsId)
                    .filter(fleetRecord -> ids.contains(fleetRecord.getKey().id()));
        }

        private Map.Entry<FleetRecord, JsonNode> withItsId(JsonNode node) {
            String id = node.path("id").asString();
            return Map.entry(new FleetRecord(subject, id), node);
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
            this.path = Pattern.compile("/api/[\\w.-]+/fleet/" + restOfPath);
            this.action = action;
            this.subject = subject;
        }
    }
}
