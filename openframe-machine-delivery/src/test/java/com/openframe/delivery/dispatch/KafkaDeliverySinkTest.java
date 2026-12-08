package com.openframe.delivery.dispatch;

import tools.jackson.databind.json.JsonMapper;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliveryAudience;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.TestPayload;
import com.openframe.kafka.producer.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.support.SendResult;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
    void accept_kafkaDown_countedAndRethrownToTheCaller() {
        // setup
        doThrow(new IllegalStateException("kafka down")).when(producer).sendAndAwaitMessage(eq(TOPIC), any(), eq(MACHINE_ID));

        // execution + verifications
        assertThatThrownBy(() -> sink.accept(request)).isInstanceOf(IllegalStateException.class);
        verify(metrics).recordDispatchFailed(DeliveryType.TOOL_INSTALLATION);
    }

    // a wait before the last send is started would never end: the first two are answered only when it starts
    @Test
    @Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void acceptAll_requests_everySendStartedBeforeAnyIsWaitedForAndEachCounted() {
        // setup
        DeliveryRequest<TestPayload> second = requestFor(SECOND_MACHINE_ID);
        DeliveryRequest<TestPayload> third = requestFor(THIRD_MACHINE_ID);
        CompletableFuture<SendResult<String, Object>> firstSend = new CompletableFuture<>();
        CompletableFuture<SendResult<String, Object>> secondSend = new CompletableFuture<>();
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(MACHINE_ID))).thenReturn(firstSend);
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(SECOND_MACHINE_ID))).thenReturn(secondSend);
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(THIRD_MACHINE_ID)))
                .thenAnswer(lastSendStarted -> answerEverySend(firstSend, secondSend));

        // execution
        sink.acceptAll(List.of(request, second, third));

        // verifications
        verify(producer, times(3)).sendAsyncMessage(eq(TOPIC), messageCaptor.capture(), any());
        assertThat(messageCaptor.getAllValues())
                .extracting(DeliveryDispatchMessage::getMachineId)
                .containsExactly(MACHINE_ID, SECOND_MACHINE_ID, THIRD_MACHINE_ID);
        assertThat(messageCaptor.getAllValues().getFirst().getPayload().get("delivery").get("dispatchId").asString())
                .isEqualTo(DISPATCH_ID);
        verify(producer, never()).sendAndAwaitMessage(any(), any(), any());
        verify(metrics, times(3)).recordDispatched(DeliveryType.TOOL_INSTALLATION, "kafka");
        verify(metrics, never()).recordDispatchFailed(any());
    }

    @Test
    void acceptAll_oneSendFails_theOthersCountedAndTheFailedMachineNamed() {
        // setup
        DeliveryRequest<TestPayload> second = requestFor(SECOND_MACHINE_ID);
        DeliveryRequest<TestPayload> third = requestFor(THIRD_MACHINE_ID);
        IllegalStateException kafkaDown = new IllegalStateException("kafka down");
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(MACHINE_ID)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(SECOND_MACHINE_ID)))
                .thenReturn(CompletableFuture.failedFuture(kafkaDown));
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(THIRD_MACHINE_ID)))
                .thenReturn(CompletableFuture.completedFuture(null));

        // execution + verifications
        assertThatThrownBy(() -> sink.acceptAll(List.of(request, second, third)))
                .isInstanceOfSatisfying(DeliveryHandOffFailedException.class, handOffFailed ->
                        assertThat(handOffFailed.getMachineIds()).containsExactly(SECOND_MACHINE_ID))
                .hasCause(kafkaDown);
        verify(metrics, times(2)).recordDispatched(DeliveryType.TOOL_INSTALLATION, "kafka");
        verify(metrics).recordDispatchFailed(DeliveryType.TOOL_INSTALLATION);
    }

    @Test
    void acceptAll_aSendCannotBeStarted_itAndTheOnesAfterItFailedAndTheStartedOneStillWaitedFor() {
        // setup
        DeliveryRequest<TestPayload> second = requestFor(SECOND_MACHINE_ID);
        DeliveryRequest<TestPayload> third = requestFor(THIRD_MACHINE_ID);
        IllegalStateException noBroker = new IllegalStateException("no broker");
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(MACHINE_ID)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(SECOND_MACHINE_ID))).thenThrow(noBroker);

        // execution + verifications
        assertThatThrownBy(() -> sink.acceptAll(List.of(request, second, third)))
                .isInstanceOfSatisfying(DeliveryHandOffFailedException.class, handOffFailed ->
                        assertThat(handOffFailed.getMachineIds()).containsExactly(SECOND_MACHINE_ID, THIRD_MACHINE_ID))
                .hasCause(noBroker);
        verify(producer, never()).sendAsyncMessage(any(), any(), eq(THIRD_MACHINE_ID));
        verify(metrics).recordDispatched(DeliveryType.TOOL_INSTALLATION, "kafka");
        verify(metrics, times(2)).recordDispatchFailed(DeliveryType.TOOL_INSTALLATION);
    }

    @Test
    void acceptAll_everySendFails_everyMachineNamedAndTheFirstFailureIsTheCause() {
        // setup
        DeliveryRequest<TestPayload> second = requestFor(SECOND_MACHINE_ID);
        IllegalStateException firstFailure = new IllegalStateException("first");
        IllegalStateException secondFailure = new IllegalStateException("second");
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(MACHINE_ID)))
                .thenReturn(CompletableFuture.failedFuture(firstFailure));
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(SECOND_MACHINE_ID)))
                .thenReturn(CompletableFuture.failedFuture(secondFailure));

        // execution + verifications
        assertThatThrownBy(() -> sink.acceptAll(List.of(request, second)))
                .isInstanceOfSatisfying(DeliveryHandOffFailedException.class, handOffFailed ->
                        assertThat(handOffFailed.getMachineIds()).containsExactly(MACHINE_ID, SECOND_MACHINE_ID))
                .hasCause(firstFailure);
        verify(metrics, never()).recordDispatched(any(), any());
        verify(metrics, times(2)).recordDispatchFailed(DeliveryType.TOOL_INSTALLATION);
    }

    @Test
    void acceptAll_rolloutFails_thrownWithoutAMachine() {
        // setup
        DeliveryRequest<TestPayload> rollout = request.toBuilder()
                .machineId(null)
                .audience(DeliveryAudience.EVERY_MACHINE)
                .build();
        IllegalStateException kafkaDown = new IllegalStateException("kafka down");
        when(producer.sendAsyncMessage(eq(TOPIC), any(), eq(TARGET_ID)))
                .thenReturn(CompletableFuture.failedFuture(kafkaDown));

        // execution + verifications
        assertThatThrownBy(() -> sink.acceptAll(List.of(rollout)))
                .isInstanceOfSatisfying(DeliveryHandOffFailedException.class, handOffFailed ->
                        assertThat(handOffFailed.getMachineIds()).isEmpty())
                .hasCause(kafkaDown);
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

    private static CompletableFuture<SendResult<String, Object>> answerEverySend(
            CompletableFuture<SendResult<String, Object>> firstSend,
            CompletableFuture<SendResult<String, Object>> secondSend) {
        firstSend.complete(null);
        secondSend.complete(null);
        return CompletableFuture.completedFuture(null);
    }
}
