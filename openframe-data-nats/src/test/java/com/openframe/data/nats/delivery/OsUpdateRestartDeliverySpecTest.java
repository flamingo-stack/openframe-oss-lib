package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMessage;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMode;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliveryRequest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateRestartDeliverySpecTest {

    private static final String MACHINE_ID = "m-1";
    private static final String REQUEST_ID = "req-1";
    private static final Instant VALID_UNTIL = Instant.parse("2026-12-13T13:00:00Z");

    private final OsUpdateRestartDeliverySpec spec = new OsUpdateRestartDeliverySpec();
    private final JsonMapper mapper = new JsonMapper();

    @Test
    void typePayloadAndSubject_restartCommandOfOneMachine() {
        // setup

        // execution
        DeliveryType type = spec.getType();
        Class<OsUpdateRestartMessage> payloadClass = spec.getPayloadClass();
        String subject = spec.subject(MACHINE_ID);
        boolean deliversToEveryMachine = spec.canDeliverToEveryMachine();

        // verifications
        assertThat(type).isEqualTo(DeliveryType.OS_UPDATE_RESTART);
        assertThat(payloadClass).isEqualTo(OsUpdateRestartMessage.class);
        assertThat(subject).isEqualTo("machine.m-1.os-update-restart");
        assertThat(deliversToEveryMachine).isFalse();
    }

    @Test
    void request_restartAtOnceSkippedOffline_oneCommandOfTheRequestAsTheSenderAsked() {
        // setup
        OsUpdateRestartDeliverySeed seed = OsUpdateRestartDeliverySeed.builder()
                .machineId(MACHINE_ID)
                .requestId(REQUEST_ID)
                .mode(OsUpdateRestartMode.FORCE)
                .offlineBehavior(DeliveryOfflineBehavior.SKIP)
                .build();

        // execution
        DeliveryRequest<OsUpdateRestartMessage> request = spec.request(seed);

        // verifications
        assertThat(request.getType()).isEqualTo(DeliveryType.OS_UPDATE_RESTART);
        assertThat(request.getTargetId()).isEqualTo(REQUEST_ID);
        assertThat(request.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(request.isForEveryMachine()).isFalse();
        assertThat(request.getDueAt()).isNull();
        assertThat(request.getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.SKIP);
        assertThat(request.getReconnectWindowSeconds()).isNull();
        OsUpdateRestartMessage payload = request.getPayload();
        assertThat(payload.getRequestId()).isEqualTo(REQUEST_ID);
        assertThat(payload.getMode()).isEqualTo(OsUpdateRestartMode.FORCE);
        assertThat(payload.getCountdownSeconds()).isNull();
        assertThat(payload.getDelivery()).isNull();
    }

    @Test
    void request_promptAskedAgainWaitingOffline_onTheRowOfTheRequest() {
        // setup
        OsUpdateRestartDeliverySeed seed = OsUpdateRestartDeliverySeed.builder()
                .machineId(MACHINE_ID)
                .requestId(REQUEST_ID)
                .mode(OsUpdateRestartMode.ASK)
                .offlineBehavior(DeliveryOfflineBehavior.RETRY_ON_RECONNECT)
                .build();

        // execution
        DeliveryRequest<OsUpdateRestartMessage> request = spec.request(seed);

        // verifications
        assertThat(request.getTargetId()).isEqualTo(REQUEST_ID);
        assertThat(request.getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.RETRY_ON_RECONNECT);
        OsUpdateRestartMessage payload = request.getPayload();
        assertThat(payload.getRequestId()).isEqualTo(REQUEST_ID);
        assertThat(payload.getMode()).isEqualTo(OsUpdateRestartMode.ASK);
        assertThat(payload.getCountdownSeconds()).isNull();
    }

    @Test
    void request_restartAfterACountdownWaitingOffline_countdownOnTheWire() {
        // setup
        OsUpdateRestartDeliverySeed seed = OsUpdateRestartDeliverySeed.builder()
                .machineId(MACHINE_ID)
                .requestId(REQUEST_ID)
                .mode(OsUpdateRestartMode.FORCE)
                .countdownSeconds(300)
                .offlineBehavior(DeliveryOfflineBehavior.RETRY_ON_RECONNECT)
                .build();

        // execution
        DeliveryRequest<OsUpdateRestartMessage> request = spec.request(seed);

        // verifications
        assertThat(request.getTargetId()).isEqualTo(REQUEST_ID);
        assertThat(request.getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.RETRY_ON_RECONNECT);
        OsUpdateRestartMessage payload = request.getPayload();
        assertThat(payload.getRequestId()).isEqualTo(REQUEST_ID);
        assertThat(payload.getMode()).isEqualTo(OsUpdateRestartMode.FORCE);
        assertThat(payload.getCountdownSeconds()).isEqualTo(300);
    }

    @Test
    void request_restartForcedWithinAReconnectWindow_windowOnTheRowAndValidUntilOnTheWire() {
        // setup
        OsUpdateRestartDeliverySeed seed = OsUpdateRestartDeliverySeed.builder()
                .machineId(MACHINE_ID)
                .requestId(REQUEST_ID)
                .mode(OsUpdateRestartMode.FORCE)
                .offlineBehavior(DeliveryOfflineBehavior.RETRY_ON_RECONNECT)
                .reconnectWindowSeconds(14400L)
                .validUntil(VALID_UNTIL)
                .build();

        // execution
        DeliveryRequest<OsUpdateRestartMessage> request = spec.request(seed);

        // verifications
        assertThat(request.getReconnectWindowSeconds()).isEqualTo(14400L);
        assertThat(request.getPayload().getValidUntil()).isEqualTo(VALID_UNTIL);
    }

    @Test
    void message_onTheWire_requestIdModeCountdownValidUntilAndTheDeliveryBlockTheAgentCopiesBack() {
        // setup
        OsUpdateRestartMessage message = OsUpdateRestartMessage.builder()
                .delivery(new DeliveryRef(DeliveryType.OS_UPDATE_RESTART, REQUEST_ID, "disp-1"))
                .requestId(REQUEST_ID)
                .mode(OsUpdateRestartMode.FORCE)
                .countdownSeconds(300)
                .validUntil(VALID_UNTIL)
                .build();

        // execution
        JsonNode json = mapper.readTree(mapper.writeValueAsString(message));

        // verifications
        assertThat(json.propertyNames())
                .containsExactlyInAnyOrder("delivery", "requestId", "mode", "countdownSeconds", "validUntil");
        assertThat(json.get("requestId").asString()).isEqualTo(REQUEST_ID);
        assertThat(json.get("mode").asString()).isEqualTo("FORCE");
        assertThat(json.get("countdownSeconds").asInt()).isEqualTo(300);
        assertThat(json.get("validUntil").asString()).isEqualTo("2026-12-13T13:00:00Z");
        assertThat(json.get("delivery").get("type").asString()).isEqualTo("OS_UPDATE_RESTART");
        assertThat(json.get("delivery").get("targetId").asString()).isEqualTo(REQUEST_ID);
        assertThat(json.get("delivery").get("dispatchId").asString()).isEqualTo("disp-1");
    }
}
