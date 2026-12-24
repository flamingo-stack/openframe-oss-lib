package com.openframe.stream.deserializer;

import com.openframe.data.model.enums.MessageType;
import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

class AccessChangeSetupReminderTest {

    private static final long PROCESSING_TIMESTAMP = 1753868000000L;

    private final ObjectMapper mapper = new JsonMapper();
    private final AccessChangeEventDeserializer deserializer = new AccessChangeEventDeserializer(mapper);

    private ObjectNode reminded;

    @BeforeEach
    void setUp() {
        reminded = mapper.createObjectNode()
                .put("accessChangeId", "ac-1")
                .put("tenantId", "tenant-1")
                .put("organizationId", "org-1")
                .put("organizationName", "Acme")
                .put("action", "CLIENT_SETUP_REMINDER_SENT")
                .put("actorType", "TECHNICIAN")
                .put("actorUserId", "user-1")
                .put("targetPersonId", "profile-1")
                .put("targetPersonName", "Rhea Patel")
                .put("occurredAt", "2026-11-10T10:15:30Z");
    }

    @Test
    void deserialize_setupReminderSent_ownTypeAndLine() {
        // setup
        CommonDebeziumMessage message = message(reminded);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result)
                .returns("Sent Rhea Patel a reminder to finish setting up their account",
                        DeserializedDebeziumMessage::getMessage)
                .returns(false, DeserializedDebeziumMessage::getSkipProcessing);
        assertThat(result.getUnifiedEventType()).hasToString("IDENTITY_CLIENT_SETUP_REMINDER_SENT");
    }

    @Test
    void deserialize_setupReminderSentWithoutAName_lineStaysReadable() {
        // setup
        reminded.remove("targetPersonName");
        CommonDebeziumMessage message = message(reminded);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        assertThat(result.getMessage()).isEqualTo("Sent a person a reminder to finish setting up their account");
    }

    private static CommonDebeziumMessage message(JsonNode after) {
        DebeziumMessage.Payload<JsonNode> payload = new DebeziumMessage.Payload<>();
        payload.setAfter(after);
        payload.setOperation("c");
        payload.setTimestamp(PROCESSING_TIMESTAMP);
        CommonDebeziumMessage message = new CommonDebeziumMessage();
        message.setPayload(payload);
        return message;
    }
}
