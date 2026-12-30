package com.openframe.delivery.dispatch;

import tools.jackson.databind.json.JsonMapper;
import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliveryAudience;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.TestPayload;
import com.openframe.kafka.producer.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KafkaDeliverySinkTest {

    private static final String TOPIC = "dev.delivery.dispatch.tenant-1";
    private static final String MACHINE_ID = "mach-42";
    private static final String TARGET_ID = "fleetmdm-agent";
    private static final String DISPATCH_ID = "d-1";
    private static final String SECOND_MACHINE_ID = "mach-43";
    private static final String THIRD_MACHINE_ID = "mach-44";

    @Mock private MessageProducer producer;
    @Mock private DeliveryMetrics metrics;

    @Captor private ArgumentCaptor<DeliveryDispatchMessage> messageCaptor;
    @Captor private ArgumentCaptor<DeliveryDispatchBatchMessage> batchCaptor;

    private KafkaDeliverySink sink;
    private DeliveryRequest<TestPayload> request;

    @BeforeEach
    void setUp() {
        sink = new KafkaDeliverySink(producer, new JsonMapper(), metrics, TOPIC);
        TestPayload payload = new TestPayload();
        payload.setValue("issued");
        payload.setDelivery(new DeliveryRef(DeliveryType.TOOL_INSTALLATION, TARGET_ID, DISPATCH_ID));
        request = DeliveryRequest.<TestPayload>builder()
                .type(DeliveryType.TOOL_INSTALLATION)
                .targetId(TARGET_ID)
                .machineId(MACHINE_ID)
                .payload(payload)
                .build();
    }

    @Test
    void accept_request_commandSentKeyedByMachineAndCounted() {
        // execution
        sink.accept(request);

        // verifications
        verify(producer).sendAndAwaitMessage(eq(TOPIC), messageCaptor.capture(), eq(MACHINE_ID));
        DeliveryDispatchMessage message = messageCaptor.getValue();
        assertThat(message.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(message.getAudience()).isEqualTo(DeliveryAudience.MACHINE);
        assertThat(message.getPayload().get("delivery").get("dispatchId").asString()).isEqualTo(DISPATCH_ID);
        assertThat(message.getPayload().get("value").asString()).isEqualTo("issued");
        assertThat(message.getDueAt()).isNull();
        verify(metrics).recordDispatched(DeliveryType.TOOL_INSTALLATION, "kafka");
    }

    @Test
    void accept_scheduledRequest_momentCarriedInTheHandOff() {
        // setup
        Instant dueAt = Instant.parse("2026-11-01T10:00:00Z");
        DeliveryRequest<TestPayload> scheduled = request.toBuilder().dueAt(dueAt).build();

        // execution
        sink.accept(scheduled);

        // verifications
        verify(producer).sendAndAwaitMessage(eq(TOPIC), messageCaptor.capture(), eq(MACHINE_ID));
        assertThat(messageCaptor.getValue().getDueAt()).isEqualTo(dueAt);
    }

    @Test
    void accept_requestWithItsOwnOfflineRule_ruleCarriedInTheHandOff() {
        // setup
        DeliveryRequest<TestPayload> skippedOffline = request.toBuilder()
                .offlineBehavior(DeliveryOfflineBehavior.SKIP)
                .reconnectWindowSeconds(600L)
                .build();

        // execution
        sink.accept(skippedOffline);

        // verifications
        verify(producer).sendAndAwaitMessage(eq(TOPIC), messageCaptor.capture(), eq(MACHINE_ID));
        DeliveryDispatchMessage message = messageCaptor.getValue();
        assertThat(message.getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.SKIP);
        assertThat(message.getReconnectWindowSeconds()).isEqualTo(600L);
    }

    @Test
    void accept_requestOfAnAuditedAction_linkToItsEventCarriedInTheHandOff() {
        // setup
        DeliveryRequest<TestPayload> linked = request.toBuilder()
                .parentEventId("event-parent")
                .rootEventId("event-root")
                .build();

        // execution
        sink.accept(linked);

        // verifications
        verify(producer).sendAndAwaitMessage(eq(TOPIC), messageCaptor.capture(), eq(MACHINE_ID));
        DeliveryDispatchMessage message = messageCaptor.getValue();
        assertThat(message.getParentEventId()).isEqualTo("event-parent");
        assertThat(message.getRootEventId()).isEqualTo("event-root");
    }

    @Test
    void accept_kafkaDown_countedAndRethrownToTheCaller() {
        // setup
        doThrow(new IllegalStateException("kafka down")).when(producer).sendAndAwaitMessage(eq(TOPIC), any(), eq(MACHINE_ID));

        // execution + verifications
        assertThatThrownBy(() -> sink.accept(request)).isInstanceOf(IllegalStateException.class);
        verify(metrics).recordDispatchFailed(DeliveryType.TOOL_INSTALLATION);
    }

    @Test
    void acceptAll_requests_oneRecordWithEveryCommandInOrderKeyedByTheFirstMachine() {
        // setup
        DeliveryRequest<TestPayload> second = requestFor(SECOND_MACHINE_ID);
        DeliveryRequest<TestPayload> third = requestFor(THIRD_MACHINE_ID);

        // execution
        sink.acceptAll(List.of(request, second, third));

        // verifications
        verify(producer).sendAndAwaitMessage(eq(TOPIC), batchCaptor.capture(), eq(MACHINE_ID));
        assertThat(batchCaptor.getValue().getMessages())
                .extracting(DeliveryDispatchMessage::getMachineId)
                .containsExactly(MACHINE_ID, SECOND_MACHINE_ID, THIRD_MACHINE_ID);
        verify(metrics, times(3)).recordDispatched(DeliveryType.TOOL_INSTALLATION, "kafka");
    }

    @Test
    void acceptAll_oneRequest_sentAsASingleHandOff() {
        // execution
        sink.acceptAll(List.of(request));

        // verifications
        verify(producer).sendAndAwaitMessage(eq(TOPIC), messageCaptor.capture(), eq(MACHINE_ID));
        assertThat(messageCaptor.getValue().getMachineId()).isEqualTo(MACHINE_ID);
        verify(metrics).recordDispatched(DeliveryType.TOOL_INSTALLATION, "kafka");
    }

    @Test
    void acceptAll_requestsOverTheSizeLimit_cutIntoRecordsInOrder() {
        // setup
        DeliveryRequest<TestPayload> first = bigRequestFor(MACHINE_ID);
        DeliveryRequest<TestPayload> second = bigRequestFor(SECOND_MACHINE_ID);
        DeliveryRequest<TestPayload> third = bigRequestFor(THIRD_MACHINE_ID);

        // execution
        sink.acceptAll(List.of(first, second, third));

        // verifications
        verify(producer, times(2)).sendAndAwaitMessage(eq(TOPIC), batchCaptor.capture(), any());
        assertThat(batchCaptor.getAllValues())
                .extracting(batch -> batch.getMessages().stream().map(DeliveryDispatchMessage::getMachineId).toList())
                .containsExactly(List.of(MACHINE_ID, SECOND_MACHINE_ID), List.of(THIRD_MACHINE_ID));
        verify(metrics, times(3)).recordDispatched(DeliveryType.TOOL_INSTALLATION, "kafka");
    }

    @Test
    void acceptAll_aLaterRecordFails_itsMachinesNamedAndTheEarlierRecordCounted() {
        // setup
        DeliveryRequest<TestPayload> first = bigRequestFor(MACHINE_ID);
        DeliveryRequest<TestPayload> second = bigRequestFor(SECOND_MACHINE_ID);
        DeliveryRequest<TestPayload> third = bigRequestFor(THIRD_MACHINE_ID);
        IllegalStateException kafkaDown = new IllegalStateException("kafka down");
        doNothing().doThrow(kafkaDown).when(producer).sendAndAwaitMessage(eq(TOPIC), any(), any());

        // execution + verifications
        assertThatThrownBy(() -> sink.acceptAll(List.of(first, second, third)))
                .isInstanceOfSatisfying(DeliveryHandOffFailedException.class, failure -> {
                    assertThat(failure.getMachineIds()).containsExactly(THIRD_MACHINE_ID);
                    assertThat(failure.getCause()).isSameAs(kafkaDown);
                });
        verify(metrics, times(2)).recordDispatched(DeliveryType.TOOL_INSTALLATION, "kafka");
        verify(metrics).recordDispatchFailed(DeliveryType.TOOL_INSTALLATION);
    }

    @Test
    void acceptAll_firstRecordFails_everyMachineNamedAndNoLaterRecordSent() {
        // setup
        DeliveryRequest<TestPayload> first = bigRequestFor(MACHINE_ID);
        DeliveryRequest<TestPayload> second = bigRequestFor(SECOND_MACHINE_ID);
        DeliveryRequest<TestPayload> third = bigRequestFor(THIRD_MACHINE_ID);
        doThrow(new IllegalStateException("kafka down"))
                .when(producer).sendAndAwaitMessage(eq(TOPIC), any(), eq(MACHINE_ID));

        // execution + verifications
        assertThatThrownBy(() -> sink.acceptAll(List.of(first, second, third)))
                .isInstanceOfSatisfying(DeliveryHandOffFailedException.class, failure -> assertThat(failure.getMachineIds())
                        .containsExactly(MACHINE_ID, SECOND_MACHINE_ID, THIRD_MACHINE_ID));
        verify(producer, never()).sendAndAwaitMessage(eq(TOPIC), any(), eq(THIRD_MACHINE_ID));
        verify(metrics, never()).recordDispatched(any(), any());
        verify(metrics, times(3)).recordDispatchFailed(DeliveryType.TOOL_INSTALLATION);
    }

    @Test
    void acceptAll_noRequest_nothingSentOrCounted() {
        // execution
        sink.acceptAll(List.of());

        // verifications
        verifyNoInteractions(producer, metrics);
    }

    private DeliveryRequest<TestPayload> requestFor(String machineId) {
        TestPayload payload = new TestPayload();
        payload.setDelivery(new DeliveryRef(DeliveryType.TOOL_INSTALLATION, TARGET_ID, DISPATCH_ID));
        return request.toBuilder()
                .machineId(machineId)
                .payload(payload)
                .build();
    }

    // two fit a record, three do not
    private DeliveryRequest<TestPayload> bigRequestFor(String machineId) {
        DeliveryRequest<TestPayload> machineRequest = requestFor(machineId);
        String value = "x".repeat(KafkaDeliverySink.MAX_BATCH_BYTES / 3);
        machineRequest.getPayload().setValue(value);
        return machineRequest;
    }
}
