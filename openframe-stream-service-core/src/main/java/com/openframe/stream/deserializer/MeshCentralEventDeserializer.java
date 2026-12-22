package com.openframe.stream.deserializer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.openframe.data.model.enums.MessageType;
import com.openframe.stream.mapping.SourceEventTypes;
import com.openframe.stream.util.TimestampParser;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

import java.util.List;
import java.util.Optional;

@Component
@Slf4j
public class MeshCentralEventDeserializer extends IntegratedToolEventDeserializer {

    private static final String FIELD_NODEID = "nodeid";
    private static final String FIELD_ETYPE = "etype";
    private static final String FIELD_ACTION = "action";
    private static final String FIELD_ID = "_id";
    private static final String FIELD_OID = "$oid";
    private static final String FIELD_MSG = "msg";
    private static final String FIELD_DOMAIN = "domain";
    private static final List<String> FIELDS_WITH_DOMAIN = List.of("ugrpid", "userid");
    private static final String FIELD_TIME = "time";
    private static final String FIELD_DATE = "$date";
    private static final String FIELD_MSG_ID = "msgid";
    private static final String FIELD_MSG_ARGS = "msgArgs";
    private static final List<String> AGENT_LOG_FIELDS = List.of(FIELD_MSG_ID, FIELD_MSG_ARGS);

    public MeshCentralEventDeserializer(ObjectMapper mapper) {
        super(mapper,
                List.of(SourceEventTypes.MeshCentral.SERVER_TIMELINE_STATS),
                List.of());
    }

    @Override
    public MessageType getType() {
        return MessageType.MESHCENTRAL_EVENT;
    }

    @Override
    protected Optional<String> getAgentId(JsonNode after) {
        if (after == null) {
            log.warn("Invalid message structure for agent ID extraction");
            return Optional.empty();
        }
        return parseAndExtractField(after, FIELD_NODEID);
    }

    @Override
    protected Optional<String> getSourceEventType(JsonNode after) {
        return parseJson(after)
                .flatMap(event -> {
                    Optional<String> etype = extractField(event, FIELD_ETYPE);
                    Optional<String> action = extractField(event, FIELD_ACTION);

                    if (etype.isPresent() && action.isPresent()) {
                        return Optional.of("%s.%s".formatted(etype.get(), action.get()));
                    }
                    return etype.or(() -> action);
                });
    }

    @Override
    protected Optional<String> getEventToolId(JsonNode after) {
        return parseJson(after)
                .flatMap(this::extractEventId);
    }

    @Override
    protected Optional<String> getMessage(JsonNode after) {
        if (after == null) {
            log.warn("Invalid message structure for message extraction");
            return Optional.empty();
        }
        return parseAndExtractField(after, FIELD_MSG);
    }

    @Override
    protected Optional<String> getTenantId(JsonNode after) {
        if (after == null) {
            return Optional.empty();
        }
        return parseAndExtractField(after, FIELD_DOMAIN)
                .or(() -> domainInsideId(after));
    }

    private Optional<String> domainInsideId(JsonNode after) {
        return FIELDS_WITH_DOMAIN.stream()
                .flatMap(field -> parseAndExtractField(after, field).stream())
                .map(id -> id.split("/"))
                .filter(parts -> parts.length == 3)
                .map(parts -> parts[1])
                .filter(StringUtils::isNotBlank)
                .findFirst();
    }

    private Optional<JsonNode> parseJson(JsonNode rawNode) {
        if (rawNode != null && rawNode.isObject()) {
            return Optional.of(rawNode);
        }
        return Optional.ofNullable(rawNode)
                .map(node -> node.asString(""))
                .filter(StringUtils::isNotBlank)
                .flatMap(json -> {
                    try {
                        return Optional.of(mapper.readTree(json));
                    } catch (JacksonException e) {
                        log.error("Failed to parse JSON from node: {}, error: {}",
                                 rawNode, e.getMessage(), e);
                        return Optional.empty();
                    }
                });
    }

    private Optional<String> parseAndExtractField(JsonNode rawNode, String fieldName) {
        return parseJson(rawNode)
                .flatMap(event -> extractField(event, fieldName));
    }

    private Optional<String> extractField(JsonNode event, String fieldName) {
        return Optional.ofNullable(event.get(fieldName))
                .map(node -> node.asString(""))
                .filter(StringUtils::isNotBlank);
    }

    private Optional<String> extractEventId(JsonNode event) {
        JsonNode idNode = event.get(FIELD_ID);
        if (idNode == null) return Optional.empty();

        return Optional.ofNullable(idNode.get(FIELD_OID))
                .map(node -> node.asString(""))
                .filter(StringUtils::isNotBlank)
                .or(() -> Optional.of(idNode.asString(""))
                        .filter(StringUtils::isNotBlank));
    }

    @Override
    protected Optional<Long> getSourceEventTimestamp(JsonNode afterField) {
        return parseJson(afterField)
                .flatMap(event -> {
                    JsonNode timeNode = event.get(FIELD_TIME);
                    if (timeNode != null && timeNode.has(FIELD_DATE)) {
                        return Optional.of(timeNode.get(FIELD_DATE).asLong(0L));
                    }
                    return Optional.empty();
                });
    }

    @Override
    protected JsonNode toEventNode(JsonNode after) {
        return parseJson(after).orElse(after);
    }

    @Override
    protected Optional<Integer> getSourceMessageId(JsonNode after) {
        return parseJson(after)
                .map(event -> event.get(FIELD_MSG_ID))
                .filter(this::isMessageId)
                .map(JsonNode::asInt);
    }

    @Override
    protected String getDetails(JsonNode after) {
        return parseJson(after)
                .map(this::agentLogDetails)
                .map(ObjectNode::toString)
                .orElse(null);
    }

    private boolean isMessageId(JsonNode msgId) {
        return msgId.isNumber() && msgId.canConvertToExactIntegral() && msgId.canConvertToInt();
    }

    private ObjectNode agentLogDetails(JsonNode event) {
        ObjectNode details = mapper.createObjectNode();
        AGENT_LOG_FIELDS.stream()
                .filter(event::has)
                .forEach(field -> copyField(event, details, field));
        return details;
    }

    private static void copyField(JsonNode from, ObjectNode to, String field) {
        JsonNode value = from.get(field);
        to.set(field, value);
    }
}
