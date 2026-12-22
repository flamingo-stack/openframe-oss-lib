package com.openframe.stream.audit;

import com.openframe.data.document.audit.AuditDetailKey;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import lombok.experimental.UtilityClass;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@UtilityClass
class ToolRows {

    static JsonNode parse(ObjectMapper mapper, String json) {
        JsonNode node = mapper.readTree(json);
        return node.isString() ? mapper.readTree(node.asString()) : node;
    }

    static String text(JsonNode node, String field) {
        return text(node.path(field));
    }

    static String text(JsonNode value) {
        if (!value.isValueNode() || value.isNull()) {
            return null;
        }
        String text = value.asString();
        return StringUtils.hasText(text) ? text : null;
    }

    static Object plain(JsonNode value) {
        return value.isArray() ? value.valueStream().map(ToolRows::scalar).toList() : scalar(value);
    }

    private static Object scalar(JsonNode value) {
        if (value.isNull() || value.isMissingNode()) {
            return null;
        }
        if (value.isBoolean()) {
            return value.booleanValue();
        }
        if (value.isIntegralNumber()) {
            return value.longValue();
        }
        if (value.isNumber()) {
            return value.doubleValue();
        }
        return value.isValueNode() ? value.asString() : value.toString();
    }

    static Instant toolTime(DeserializedDebeziumMessage message) {
        return Instant.ofEpochMilli(message.getEventTimestamp());
    }

    static Map<String, Object> baseDetails(DeserializedDebeziumMessage message) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put(AuditDetailKey.TOOL_EVENT_TYPE.getKey(), message.getSourceEventType());
        return details;
    }
}
