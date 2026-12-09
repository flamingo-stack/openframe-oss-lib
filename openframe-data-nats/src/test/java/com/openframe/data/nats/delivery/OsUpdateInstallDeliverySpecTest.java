package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.rmm.model.OsUpdateInstallMessage;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliveryRequest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateInstallDeliverySpecTest {

    private static final String MACHINE_ID = "m-1";
    private static final String REQUEST_ID = "req-1";
    private static final String CUMULATIVE_UPDATE = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final long RESTART_DEADLINE_SECONDS = 604_800L;
    private static final int RESTART_COUNTDOWN_SECONDS = 300;
    private static final Instant START_BEFORE = Instant.parse("2026-12-10T01:00:00Z");
    private static final Instant ISSUED_AT = Instant.parse("2026-12-09T22:15:00Z");
    private static final String DEFENDER_UPDATE = "ffeeddcc-1111-2222-3333-445566778899:198";

    private final OsUpdateInstallDeliverySpec spec = new OsUpdateInstallDeliverySpec();
    private final JsonMapper mapper = new JsonMapper();

    @Test
    void typePayloadAndSubject_installCommandOfOneMachine() {
        // setup

        // execution
        DeliveryType type = spec.getType();
        Class<OsUpdateInstallMessage> payloadClass = spec.getPayloadClass();
        String subject = spec.subject(MACHINE_ID);
        boolean deliversToEveryMachine = spec.canDeliverToEveryMachine();

        // verifications
        assertThat(type).isEqualTo(DeliveryType.OS_UPDATE_INSTALL);
        assertThat(payloadClass).isEqualTo(OsUpdateInstallMessage.class);
        assertThat(subject).isEqualTo("machine.m-1.os-update-install");
        assertThat(deliversToEveryMachine).isFalse();
    }

    @Test
    void request_seedWithTwoUpdates_oneCommandOfTheRequestWithBothAndNoDeliveryBlock() {
        // setup
        OsUpdateInstallDeliverySeed seed = OsUpdateInstallDeliverySeed.builder()
                .machineId(MACHINE_ID)
                .requestId(REQUEST_ID)
                .identifiers(List.of(CUMULATIVE_UPDATE, DEFENDER_UPDATE))
                .build();

        // execution
        DeliveryRequest<OsUpdateInstallMessage> request = spec.request(seed);

        // verifications
        assertThat(request.getType()).isEqualTo(DeliveryType.OS_UPDATE_INSTALL);
        assertThat(request.getTargetId()).isEqualTo(REQUEST_ID);
        assertThat(request.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(request.isForEveryMachine()).isFalse();
        assertThat(request.getDueAt()).isNull();
        assertThat(request.getOfflineBehavior()).isNull();
        assertThat(request.getReconnectWindowSeconds()).isNull();
        OsUpdateInstallMessage payload = request.getPayload();
        assertThat(payload.getRequestId()).isEqualTo(REQUEST_ID);
        assertThat(payload.getIdentifiers()).containsExactly(CUMULATIVE_UPDATE, DEFENDER_UPDATE);
        assertThat(payload.getDelivery()).isNull();
    }

    @Test
    void message_onTheWire_requestIdIdentifiersAndTheDeliveryBlockTheAgentCopiesBack() {
        // setup
        OsUpdateInstallMessage message = OsUpdateInstallMessage.builder()
                .delivery(new DeliveryRef(DeliveryType.OS_UPDATE_INSTALL, REQUEST_ID, "disp-1"))
                .requestId(REQUEST_ID)
                .identifiers(List.of(CUMULATIVE_UPDATE, DEFENDER_UPDATE))
                .build();

        // execution
        JsonNode json = mapper.readTree(mapper.writeValueAsString(message));

        // verifications
        assertThat(json.propertyNames()).containsExactlyInAnyOrder("delivery", "requestId", "identifiers");
        assertThat(json.get("requestId").asString()).isEqualTo(REQUEST_ID);
        assertThat(json.get("identifiers")).extracting(JsonNode::asString)
                .containsExactly(CUMULATIVE_UPDATE, DEFENDER_UPDATE);
        assertThat(json.get("delivery").get("type").asString()).isEqualTo("OS_UPDATE_INSTALL");
        assertThat(json.get("delivery").get("targetId").asString()).isEqualTo(REQUEST_ID);
        assertThat(json.get("delivery").get("dispatchId").asString()).isEqualTo("disp-1");
    }

    @Test
    void request_seedWithRestartRulesAndAStartBefore_commandCarriesThem() {
        // setup
        OsUpdateInstallDeliverySeed seed = OsUpdateInstallDeliverySeed.builder()
                .machineId(MACHINE_ID)
                .requestId(REQUEST_ID)
                .identifiers(List.of(CUMULATIVE_UPDATE))
                .restartDeadlineSeconds(RESTART_DEADLINE_SECONDS)
                .restartCountdownSeconds(RESTART_COUNTDOWN_SECONDS)
                .startBefore(START_BEFORE)
                .issuedAt(ISSUED_AT)
                .build();

        // execution
        DeliveryRequest<OsUpdateInstallMessage> request = spec.request(seed);

        // verifications
        OsUpdateInstallMessage payload = request.getPayload();
        assertThat(payload.getRestartDeadlineSeconds()).isEqualTo(RESTART_DEADLINE_SECONDS);
        assertThat(payload.getRestartCountdownSeconds()).isEqualTo(RESTART_COUNTDOWN_SECONDS);
        assertThat(payload.getStartBefore()).isEqualTo(START_BEFORE);
        assertThat(payload.getIssuedAt()).isEqualTo(ISSUED_AT);
    }

    @Test
    void message_withRestartRulesAndAStartBefore_onTheWireAsTheAgentReadsThem() {
        // setup
        OsUpdateInstallMessage message = OsUpdateInstallMessage.builder()
                .requestId(REQUEST_ID)
                .identifiers(List.of(CUMULATIVE_UPDATE))
                .restartDeadlineSeconds(RESTART_DEADLINE_SECONDS)
                .restartCountdownSeconds(RESTART_COUNTDOWN_SECONDS)
                .startBefore(START_BEFORE)
                .issuedAt(ISSUED_AT)
                .build();

        // execution
        JsonNode json = mapper.readTree(mapper.writeValueAsString(message));

        // verifications
        assertThat(json.get("restartDeadlineSeconds").asLong()).isEqualTo(RESTART_DEADLINE_SECONDS);
        assertThat(json.get("restartCountdownSeconds").asInt()).isEqualTo(RESTART_COUNTDOWN_SECONDS);
        assertThat(json.get("startBefore").asString()).isEqualTo("2026-12-10T01:00:00Z");
        assertThat(json.get("issuedAt").asString()).isEqualTo("2026-12-09T22:15:00Z");
    }

    @Test
    void message_technicianInstallOfADeviceInNoPolicy_noRestartRulesAndNoStartBeforeOnTheWire() {
        // setup
        OsUpdateInstallMessage message = OsUpdateInstallMessage.builder()
                .requestId(REQUEST_ID)
                .identifiers(List.of(CUMULATIVE_UPDATE))
                .build();

        // execution
        JsonNode json = mapper.readTree(mapper.writeValueAsString(message));

        // verifications
        assertThat(json.propertyNames()).containsExactlyInAnyOrder("requestId", "identifiers");
    }
}
