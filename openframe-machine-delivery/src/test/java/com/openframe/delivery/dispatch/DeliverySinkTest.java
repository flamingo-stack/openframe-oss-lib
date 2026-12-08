package com.openframe.delivery.dispatch;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.TestPayload;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeliverySinkTest {

    private List<DeliveryRequest<? extends DeliveryPayload>> accepted;
    private DeliveryRequest<TestPayload> request;
    private DeliveryRequest<TestPayload> otherRequest;

    @BeforeEach
    void setUp() {
        accepted = new ArrayList<>();
        request = requestFor("mach-42");
        otherRequest = requestFor("mach-43");
    }

    @Test
    void acceptAll_sinkWithoutAHandOffForMany_eachRequestAcceptedInOrder() {
        // setup
        DeliverySink sink = accepted::add;

        // execution
        sink.acceptAll(List.of(request, otherRequest));

        // verifications
        assertThat(accepted).containsExactly(request, otherRequest);
    }

    @Test
    void acceptAll_aRequestFails_theOnesAfterItNotAcceptedAndTheFailurePassedOn() {
        // setup
        IllegalStateException natsDown = new IllegalStateException("nats down");
        DeliverySink sink = failing -> {
            accepted.add(failing);
            throw natsDown;
        };

        // execution + verifications
        assertThatThrownBy(() -> sink.acceptAll(List.of(request, otherRequest))).isSameAs(natsDown);
        assertThat(accepted).containsExactly(request);
    }

    private static DeliveryRequest<TestPayload> requestFor(String machineId) {
        return DeliveryRequest.<TestPayload>builder()
                .type(DeliveryType.TOOL_INSTALLATION)
                .targetId("fleetmdm-agent")
                .machineId(machineId)
                .payload(new TestPayload())
                .build();
    }
}
