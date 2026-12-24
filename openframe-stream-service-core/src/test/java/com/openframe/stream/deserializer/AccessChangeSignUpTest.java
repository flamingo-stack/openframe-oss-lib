package com.openframe.stream.deserializer;

import com.openframe.data.model.enums.MessageType;
import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

class AccessChangeSignUpTest {

    private static final long PROCESSING_TIMESTAMP = 1753868000000L;
    private static final String LINE = "Rhea Patel created their own account";

    private final ObjectMapper mapper = new JsonMapper();
    private final AccessChangeEventDeserializer deserializer = new AccessChangeEventDeserializer(mapper);

    private ObjectNode signedUp;

    @BeforeEach
    void setUp() {
        signedUp = mapper.createObjectNode()
                .put("accessChangeId", "ac-1")
                .put("tenantId", "tenant-1")
                .put("organizationId", "org-1")
                .put("organizationName", "Acme")
                .put("action", "CLIENT_ACCOUNT_CREATED_BY_SIGN_UP")
                .put("actorType", "PERSON")
                .put("targetPersonId", "profile-1")
                .put("targetPersonName", "Rhea Patel")
                .put("occurredAt", "2026-11-10T10:15:30Z");
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "false"})
    void deserialize_accountCreatedBySignUp_detailsCarryTheDeviceAndIfTheProfileIsNew(String newProfile) {
        // setup
        signedUp.put("machineId", "machine-1").put("newProfile", newProfile);
        CommonDebeziumMessage message = message(signedUp);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("machineId").asString()).isEqualTo("machine-1");
        assertThat(details.path("newProfile").asString()).isEqualTo(newProfile);
        assertThat(result.getMessage()).isEqualTo(LINE);
    }

    @Test
    void deserialize_accountCreatedBySignUpWithoutDetails_lineStillBuilt() {
        // setup
        CommonDebeziumMessage message = message(signedUp);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.has("machineId")).isFalse();
        assertThat(details.has("newProfile")).isFalse();
        assertThat(result)
                .returns(LINE, DeserializedDebeziumMessage::getMessage)
                .returns(false, DeserializedDebeziumMessage::getSkipProcessing);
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
