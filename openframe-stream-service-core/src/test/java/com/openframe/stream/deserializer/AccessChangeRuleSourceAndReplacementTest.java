package com.openframe.stream.deserializer;

import com.openframe.data.model.enums.MessageType;
import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

class AccessChangeRuleSourceAndReplacementTest {

    private static final long PROCESSING_TIMESTAMP = 1753868000000L;
    private static final String RULE_LINE = "Changed a sign-in rule for Acme";
    private static final String SET_UP_LINE = "Rhea Patel set up an authenticator app";
    private static final String PERSON_ADDRESS = "rhea@acme.example";

    private final ObjectMapper mapper = new JsonMapper();
    private final AccessChangeEventDeserializer deserializer = new AccessChangeEventDeserializer(mapper);

    @ParameterizedTest
    @ValueSource(strings = {"SIGN_IN_SETTING_CHANGED", "SECOND_FACTOR_TURNED_OFF"})
    void deserialize_ruleWithTheSameValueFromAnotherSource_detailsCarryBothSources(String action) {
        // setup
        ObjectNode row = ruleRow(action).put("newValue", "30").put("oldSource", "CUSTOMER").put("newSource", "MSP");
        CommonDebeziumMessage message = message(row);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("oldSource").asString()).isEqualTo("CUSTOMER");
        assertThat(details.path("newSource").asString()).isEqualTo("MSP");
        assertThat(details.path("oldValue").asString()).isEqualTo("30");
    }

    @Test
    void deserialize_ruleChangeWithoutSources_noSourcesInTheDetailsAndTheSameLine() {
        // setup
        ObjectNode row = ruleRow("SIGN_IN_SETTING_CHANGED").put("newValue", "7");
        CommonDebeziumMessage message = message(row);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.has("oldSource")).isFalse();
        assertThat(details.has("newSource")).isFalse();
        assertThat(result.getMessage()).isEqualTo(RULE_LINE);
    }

    @Test
    void deserialize_ruleChangeWithAnAddressBesideTheSources_onlyTheSourcesAreAdded() {
        // setup
        ObjectNode row = ruleRow("SIGN_IN_SETTING_CHANGED").put("newValue", "7").put("oldSource", "BUILT_IN")
                .put("newSource", "CUSTOMER").put("email", PERSON_ADDRESS).put("sourceAddress", PERSON_ADDRESS);
        CommonDebeziumMessage message = message(row);
        JsonNode expected = mapper.createObjectNode().put("actorType", "TECHNICIAN").put("setting", "sessionDays")
                .put("oldValue", "30").put("newValue", "7").put("oldSource", "BUILT_IN").put("newSource", "CUSTOMER");

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details).isEqualTo(expected);
        assertThat(result.getMessage()).isEqualTo(RULE_LINE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "false"})
    void deserialize_authenticatorAppSetUp_detailsCarryIfAnotherWasReplaced(String replaced) {
        // setup
        ObjectNode row = setUpRow().put("replaced", replaced);
        CommonDebeziumMessage message = message(row);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.path("replaced").asString()).isEqualTo(replaced);
        assertThat(result.getMessage()).isEqualTo(SET_UP_LINE);
    }

    @Test
    void deserialize_authenticatorAppSetUpWithoutTheDetail_theSameLine() {
        // setup
        ObjectNode row = setUpRow();
        CommonDebeziumMessage message = message(row);

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details.has("replaced")).isFalse();
        assertThat(result.getMessage()).isEqualTo(SET_UP_LINE);
    }

    @Test
    void deserialize_authenticatorAppSetUpWithASecretAndAnAddressBesideTheDetail_onlyTheDetailIsAdded() {
        // setup
        ObjectNode row = setUpRow().put("replaced", "true").put("email", PERSON_ADDRESS)
                .put("secret", "not-for-the-log");
        CommonDebeziumMessage message = message(row);
        JsonNode expected = mapper.createObjectNode().put("actorType", "PERSON").put("targetPersonId", "profile-1")
                .put("replaced", "true");

        // execution
        DeserializedDebeziumMessage result = deserializer.deserialize(message, MessageType.ACCESS_CHANGE_EVENT);

        // verifications
        JsonNode details = mapper.readTree(result.getDetails());
        assertThat(details).isEqualTo(expected);
        assertThat(result.getMessage()).isEqualTo(SET_UP_LINE);
    }

    private ObjectNode ruleRow(String action) {
        return rowOf(action, "TECHNICIAN").put("setting", "sessionDays").put("oldValue", "30");
    }

    private ObjectNode setUpRow() {
        return rowOf("SECOND_FACTOR_SET_UP", "PERSON")
                .put("targetPersonId", "profile-1")
                .put("targetPersonName", "Rhea Patel");
    }

    private ObjectNode rowOf(String action, String actorType) {
        return mapper.createObjectNode()
                .put("accessChangeId", "ac-1")
                .put("tenantId", "tenant-1")
                .put("organizationId", "org-1")
                .put("organizationName", "Acme")
                .put("action", action)
                .put("actorType", actorType)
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
