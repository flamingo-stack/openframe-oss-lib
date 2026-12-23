package com.openframe.client.service.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.model.ToolInstallationMessage;
import com.openframe.delivery.dispatch.DeliveryPublisher;
import com.openframe.delivery.dispatch.DeliveryRecordOutcome;
import com.openframe.delivery.dispatch.DeliveryRecorder;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.rollout.DeliveryRolloutRecorder;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliveryAudience;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.delivery.spec.DeliverySpec;
import com.openframe.delivery.spec.DeliverySpecRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LocalDeliverySinkTest {

    private static final String MACHINE_ID = "mach-42";
    private static final String TARGET_ID = "fleetmdm-agent";
    private static final String SUBJECT = "machine.mach-42.tool-installation";
    private static final String OTHER_MACHINE_ID = "mach-43";
    private static final String OTHER_SUBJECT = "machine.mach-43.tool-installation";

    @Mock private DeliverySpecRegistry registry;
    @Mock private DeliveryRecorder recorder;
    @Mock private DeliveryRolloutRecorder rollouts;
    @Mock private DeliveryPublisher publisher;
    @Mock private DeliveryMetrics metrics;
    @Mock private DeliverySpec<DeliverySeed, DeliveryPayload> spec;

    @InjectMocks private LocalDeliverySink sink;

    private ToolInstallationMessage payload;
    private DeliveryRequest<ToolInstallationMessage> request;

    @BeforeEach
    void setUp() {
        lenient().when(spec.wireForm(any())).thenAnswer(invocation -> invocation.getArgument(0));
        payload = new ToolInstallationMessage();
        payload.setDelivery(new DeliveryRef(DeliveryType.TOOL_INSTALLATION, TARGET_ID, "d-1"));
        request = DeliveryRequest.<ToolInstallationMessage>builder()
                .type(DeliveryType.TOOL_INSTALLATION)
                .targetId(TARGET_ID)
                .machineId(MACHINE_ID)
                .payload(payload)
                .build();
    }

    @Test
    void accept_requestForEveryMachine_rolloutRecordedNothingPublished() {
        // setup
        DeliveryRequest<ToolInstallationMessage> forEveryMachine = DeliveryRequest.<ToolInstallationMessage>builder()
                .type(DeliveryType.TOOL_INSTALLATION)
                .targetId(TARGET_ID)
                .audience(DeliveryAudience.EVERY_MACHINE)
                .payload(payload)
                .build();

        doReturn(spec).when(registry).require(DeliveryType.TOOL_INSTALLATION);
        when(spec.canDeliverToEveryMachine()).thenReturn(true);

        // execution
        sink.accept(forEveryMachine);

        // verifications
        verify(rollouts).record(forEveryMachine);
        verifyNoInteractions(recorder, publisher);
    }

    @Test
    void accept_wildcardOnATypeThatDeliversToOneMachineAtATime_goesTheOrdinaryWay() {
        // setup
        DeliveryRequest<ToolInstallationMessage> forEveryMachine = DeliveryRequest.<ToolInstallationMessage>builder()
                .type(DeliveryType.TOOL_INSTALLATION)
                .targetId(TARGET_ID)
                .audience(DeliveryAudience.EVERY_MACHINE)
                .payload(payload)
                .build();
        doReturn(spec).when(registry).require(DeliveryType.TOOL_INSTALLATION);
        when(spec.canDeliverToEveryMachine()).thenReturn(false);
        when(recorder.record(forEveryMachine)).thenThrow(new IllegalArgumentException("A wildcard is not a machine"));

        // execution + verifications
        assertThatThrownBy(() -> sink.accept(forEveryMachine)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(rollouts, publisher);
    }

    @Test
    void accept_newDispatch_rowRecordedThenPublishedToSpecSubject() {
        // setup
        when(recorder.record(request)).thenReturn(DeliveryRecordOutcome.RECORDED);
        doReturn(spec).when(registry).require(DeliveryType.TOOL_INSTALLATION);
        when(spec.subject(MACHINE_ID)).thenReturn(SUBJECT);

        // execution
        boolean taken = sink.accept(request);

        // verifications
        assertThat(taken).isTrue();
        verify(publisher).publish(SUBJECT, payload);
        verify(metrics).recordDispatched(DeliveryType.TOOL_INSTALLATION, "local");
    }

    @Test
    void accept_natsDown_rowKeptAndNothingThrown() {
        // setup
        when(recorder.record(request)).thenReturn(DeliveryRecordOutcome.RECORDED);
        doReturn(spec).when(registry).require(DeliveryType.TOOL_INSTALLATION);
        when(spec.subject(MACHINE_ID)).thenReturn(SUBJECT);
        doThrow(new IllegalStateException("nats down")).when(publisher).publish(SUBJECT, payload);

        // execution
        sink.accept(request);

        // verifications
        verify(metrics).recordPublishFailed(DeliveryType.TOOL_INSTALLATION);
        verify(metrics, never()).recordDispatched(any(), any());
    }

    @Test
    void accept_machineNotOnline_rowHeldForTheSweepNothingPublished() {
        // setup
        when(recorder.record(request)).thenReturn(DeliveryRecordOutcome.HELD);

        // execution
        boolean taken = sink.accept(request);

        // verifications
        assertThat(taken).isTrue();
        verifyNoInteractions(publisher, registry);
        verify(metrics).recordDispatchHeld(DeliveryType.TOOL_INSTALLATION);
        verify(metrics, never()).recordDispatched(any(), any());
    }

    @Test
    void accept_replayedHandOff_nothingPublished() {
        // setup
        when(recorder.record(request)).thenReturn(DeliveryRecordOutcome.REPLAYED);

        // execution
        boolean taken = sink.accept(request);

        // verifications
        assertThat(taken).isFalse();
        verifyNoInteractions(publisher, registry);
        verify(metrics).recordDispatchDuplicate(DeliveryType.TOOL_INSTALLATION);
    }

    @Test
    void accept_outrankedByANewerDispatch_nothingPublished() {
        // setup
        when(recorder.record(request)).thenReturn(DeliveryRecordOutcome.OUTRANKED);

        // execution
        boolean taken = sink.accept(request);

        // verifications
        assertThat(taken).isFalse();
        verifyNoInteractions(publisher, registry);
        verify(metrics).recordDispatchRejected(LocalDeliverySink.REJECTED_OUTRANKED);
    }

    @Test
    void acceptAll_requests_eachRecordedAndPublishedInOrder() {
        // setup
        DeliveryRequest<ToolInstallationMessage> otherRequest = request.toBuilder().machineId(OTHER_MACHINE_ID).build();
        when(recorder.record(any())).thenReturn(DeliveryRecordOutcome.RECORDED);
        doReturn(spec).when(registry).require(DeliveryType.TOOL_INSTALLATION);
        when(spec.subject(MACHINE_ID)).thenReturn(SUBJECT);
        when(spec.subject(OTHER_MACHINE_ID)).thenReturn(OTHER_SUBJECT);

        // execution
        sink.acceptAll(List.of(request, otherRequest));

        // verifications
        InOrder publishes = inOrder(publisher);
        publishes.verify(publisher).publish(SUBJECT, payload);
        publishes.verify(publisher).publish(OTHER_SUBJECT, payload);
    }

    @Test
    void acceptAll_firstRequestFails_theOnesAfterItNotRecordedAndTheFailurePassedOn() {
        // setup
        DeliveryRequest<ToolInstallationMessage> otherRequest = request.toBuilder().machineId(OTHER_MACHINE_ID).build();
        when(recorder.record(request)).thenThrow(new IllegalStateException("mongo away"));

        // execution + verifications
        assertThatThrownBy(() -> sink.acceptAll(List.of(request, otherRequest))).hasMessage("mongo away");
        verify(recorder, never()).record(otherRequest);
        verifyNoInteractions(publisher);
    }
}
