package com.openframe.stream.deserializer;

import com.openframe.data.model.enums.MessageType;
import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

class AccessChangePrimaryUserActorTest {

    private static final long PROCESSING_TIMESTAMP = 1753868000000L;
    private static final String PERSON_ID = "profile-1";
    private static final String TECHNICIAN_ID = "user-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String DEVICE_NAME = "LT-0455";

    private final ObjectMapper mapper = new JsonMapper();
    private final AccessChangeEventDeserializer deserializer = new AccessChangeEventDeserializer(mapper);

    @Test
    void deserialize_primaryUserSetByTheSignIn_detailsNameThePersonAsTheActor() {
        // setup
        ObjectNode row = primaryUserSetBy("PERSON");
        CommonDebeziumMessage message = message(row);
        JsonNode expected = mapper.createObjectNode()
                .put("actorType", "PERSON")
                .put("targetPersonId", PERSON_ID)
                .put("machineId", MACHINE_ID)
                .put("deviceName", DEVICE_NAME);

        // execution
        DeserializedDebeziumMessage line = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(line.getDetails());
        assertThat(details).isEqualTo(expected);
    }

    @Test
    void deserialize_primaryUserSetByATechnician_detailsNameTheTechnicianAsTheActor() {
        // setup
        ObjectNode row = primaryUserSetBy("TECHNICIAN").put("actorUserId", TECHNICIAN_ID);
        CommonDebeziumMessage message = message(row);
        JsonNode expected = mapper.createObjectNode()
                .put("actorType", "TECHNICIAN")
                .put("actorUserId", TECHNICIAN_ID)
                .put("targetPersonId", PERSON_ID)
                .put("machineId", MACHINE_ID)
                .put("deviceName", DEVICE_NAME);

        // execution
        DeserializedDebeziumMessage line = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(line.getDetails());
        assertThat(details).isEqualTo(expected);
    }

    private ObjectNode primaryUserSetBy(String actorType) {
        return mapper.createObjectNode()
                .put("accessChangeId", "ac-1")
                .put("tenantId", "tenant-1")
                .put("organizationId", "org-1")
                .put("action", "DEVICE_PRIMARY_USER_SET")
                .put("actorType", actorType)
                .put("targetPersonId", PERSON_ID)
                .put("targetPersonName", "Rhea Patel")
                .put("machineId", MACHINE_ID)
                .put("deviceName", DEVICE_NAME)
                .put("occurredAt", "2026-11-10T10:15:30Z");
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
