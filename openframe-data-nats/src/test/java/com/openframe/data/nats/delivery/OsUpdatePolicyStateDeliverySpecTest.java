package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.rmm.model.OsUpdatePolicyStateMessage;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliveryRequest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyStateDeliverySpecTest {

    private static final String MACHINE_ID = "m-1";

    private final OsUpdatePolicyStateDeliverySpec spec = new OsUpdatePolicyStateDeliverySpec();
    private final JsonMapper mapper = new JsonMapper();

    @Test
    void typePayloadAndSubject_stateOfOneMachine() {
        // execution
        DeliveryType type = spec.getType();
        Class<OsUpdatePolicyStateMessage> payloadClass = spec.getPayloadClass();
        String subject = spec.subject(MACHINE_ID);
        boolean deliversToEveryMachine = spec.canDeliverToEveryMachine();

        // verifications
        assertThat(type).isEqualTo(DeliveryType.OS_UPDATE_POLICY_STATE);
        assertThat(payloadClass).isEqualTo(OsUpdatePolicyStateMessage.class);
        assertThat(subject).isEqualTo("machine.m-1.os-update-policy-state");
        assertThat(deliversToEveryMachine).isFalse();
    }

    @Test
    void request_twoStatesOfOneMachine_sameTarget() {
        // setup
        OsUpdatePolicyStateDeliverySeed on = new OsUpdatePolicyStateDeliverySeed(MACHINE_ID, true);
        OsUpdatePolicyStateDeliverySeed off = new OsUpdatePolicyStateDeliverySeed(MACHINE_ID, false);

        // execution
        DeliveryRequest<OsUpdatePolicyStateMessage> onRequest = spec.request(on);
        DeliveryRequest<OsUpdatePolicyStateMessage> offRequest = spec.request(off);

        // verifications
        assertThat(onRequest.getType()).isEqualTo(DeliveryType.OS_UPDATE_POLICY_STATE);
        assertThat(onRequest.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(onRequest.getTargetId()).isEqualTo(offRequest.getTargetId());
        assertThat(onRequest.getPayload().isAutoUpdateByPolicy()).isTrue();
        assertThat(offRequest.getPayload().isAutoUpdateByPolicy()).isFalse();
    }

    @Test
    void message_onTheWire_falseIsWrittenAndTheDeliveryBlockIsThere() {
        // setup
        OsUpdatePolicyStateMessage message = OsUpdatePolicyStateMessage.builder()
                .delivery(new DeliveryRef(DeliveryType.OS_UPDATE_POLICY_STATE, MACHINE_ID, "disp-1"))
                .autoUpdateByPolicy(false)
                .build();

        // execution
        JsonNode json = mapper.readTree(mapper.writeValueAsString(message));

        // verifications
        assertThat(json.propertyNames()).containsExactlyInAnyOrder("delivery", "autoUpdateByPolicy");
        assertThat(json.get("autoUpdateByPolicy").asBoolean()).isFalse();
        assertThat(json.get("delivery").get("type").asString()).isEqualTo("OS_UPDATE_POLICY_STATE");
        assertThat(json.get("delivery").get("targetId").asString()).isEqualTo(MACHINE_ID);
    }
}
