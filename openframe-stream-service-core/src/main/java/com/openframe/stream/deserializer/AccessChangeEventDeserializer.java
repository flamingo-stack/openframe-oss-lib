package com.openframe.stream.deserializer;

import com.openframe.data.model.enums.UnifiedEventType;
import com.openframe.data.model.enums.IntegratedToolType;
import com.openframe.data.model.enums.MessageType;
import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class AccessChangeEventDeserializer implements KafkaMessageDeserializer {

    private static final DateTimeFormatter DAY_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd")
            .withZone(ZoneOffset.UTC);
    private static final String TOOL_EVENT_ID_SEPARATOR = "-";
    private static final List<String> DETAIL_FIELDS = List.of(AccessChangeRow.FIELD_ACTOR_TYPE, "actorUserId",
            "targetPersonId", AccessChangeRow.FIELD_SYSTEM, AccessChangeRow.FIELD_EVIDENCE,
            AccessChangeRow.FIELD_REASON, "connectionId", "externalKey", "signInName",
            AccessChangeRow.FIELD_CHANGED_FIELDS, "customersAdded", "customersRemoved", "otherProfileId",
            AccessChangeRow.FIELD_OTHER_PROFILE_NAME, "reasons", "foldedProfileId",
            AccessChangeRow.FIELD_FOLDED_NAME);

    private final ObjectMapper mapper;

    @Override
    public MessageType getType() {
        return MessageType.ACCESS_CHANGE_EVENT;
    }

    @Override
    public DeserializedDebeziumMessage deserialize(CommonDebeziumMessage message, MessageType type) {
        DebeziumMessage.Payload<JsonNode> payload = message.getPayload();
        JsonNode after = payload.getAfter();
        if (after == null || after.isNull()) {
            return skipped(payload, null);
        }
        AccessChangeRow change = new AccessChangeRow(after);
        String action = change.text(AccessChangeRow.FIELD_ACTION);
        String accessChangeId = change.text(AccessChangeRow.FIELD_ACCESS_CHANGE_ID);
        Instant occurredAt = occurredAtOf(change);
        if (occurredAt == null) {
            log.warn("Skipping access change {} without a valid occurredAt", accessChangeId);
            return skipped(payload, action);
        }
        UnifiedEventType eventType = AccessChangeLine.eventTypeOf(action);
        boolean unknownAction = eventType == UnifiedEventType.UNKNOWN;
        if (unknownAction) {
            log.warn("Skipping access change {} with unknown action {}", accessChangeId, action);
        }
        String ingestDay = DAY_FORMATTER.format(occurredAt);
        String organizationId = change.text(AccessChangeRow.FIELD_ORGANIZATION_ID);
        String toolEventId = toolEventId(accessChangeId, organizationId);
        String readableMessage = AccessChangeLine.lineOf(action, change);
        IntegratedToolType integratedToolType = type.getIntegratedToolType();
        String debeziumMessage = after.toString();
        String details = details(after);
        long eventTimestamp = occurredAt.toEpochMilli();
        String tenantId = change.text(AccessChangeRow.FIELD_TENANT_ID);
        String organizationName = change.text(AccessChangeRow.FIELD_ORGANIZATION_NAME);
        return DeserializedDebeziumMessage.builder()
                .payload(payload)
                .ingestDay(ingestDay)
                .sourceEventType(action)
                .toolEventId(toolEventId)
                .unifiedEventType(eventType)
                .message(readableMessage)
                .integratedToolType(integratedToolType)
                .debeziumMessage(debeziumMessage)
                .details(details)
                .eventTimestamp(eventTimestamp)
                .skipProcessing(unknownAction)
                .isVisible(true)
                .tenantId(tenantId)
                .organizationId(organizationId)
                .organizationName(organizationName)
                .build();
    }

    private static Instant occurredAtOf(AccessChangeRow change) {
        String occurredAtText = change.text(AccessChangeRow.FIELD_OCCURRED_AT);
        if (occurredAtText == null) {
            return null;
        }
        try {
            return Instant.parse(occurredAtText);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static DeserializedDebeziumMessage skipped(DebeziumMessage.Payload<JsonNode> payload, String action) {
        return DeserializedDebeziumMessage.builder()
                .payload(payload)
                .sourceEventType(action)
                .unifiedEventType(UnifiedEventType.UNKNOWN)
                .skipProcessing(true)
                .build();
    }

    private static String toolEventId(String accessChangeId, String organizationId) {
        if (organizationId == null) {
            return accessChangeId;
        }
        return accessChangeId + TOOL_EVENT_ID_SEPARATOR + organizationId;
    }

    private String details(JsonNode after) {
        ObjectNode details = mapper.createObjectNode();
        DETAIL_FIELDS.stream()
                .filter(after::hasNonNull)
                .forEach(field -> copyField(after, details, field));
        return details.toString();
    }

    private static void copyField(JsonNode after, ObjectNode details, String field) {
        JsonNode value = after.get(field);
        details.set(field, value);
    }
}
