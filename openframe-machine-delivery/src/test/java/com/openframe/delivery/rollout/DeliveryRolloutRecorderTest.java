package com.openframe.delivery.rollout;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.openframe.data.document.delivery.DeliveryRolloutStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDeliveryRollout;
import com.openframe.data.repository.delivery.MachineDeliveryRolloutRepository;
import com.openframe.data.repository.delivery.MachineDeliverySequenceRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.dispatch.DeliveryPayloadJson;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliveryAudience;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.TestPayload;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryRolloutRecorderTest {

    private static final String TARGET_ID = "openframe-client";
    private static final String TENANT_ID = "t-1";
    private static final int SEQUENCE = 7;

    @Mock private MachineDeliveryRolloutRepository repository;
    @Mock private MachineDeliverySequenceRepository sequences;
    @Mock private TenantIdProvider tenants;
    @Mock private DeliveryMetrics metrics;

    @Captor private ArgumentCaptor<MachineDeliveryRollout> rolloutCaptor;

    private DeliveryRolloutRecorder recorder;
    private DeliveryRequest<TestPayload> request;

    @BeforeEach
    void setUp() {
        recorder = new DeliveryRolloutRecorder(repository, sequences, new DeliveryPayloadJson(new JsonMapper()), tenants, metrics);
        TestPayload payload = new TestPayload();
        payload.setValue("1.5.11");
        payload.setDelivery(new DeliveryRef(DeliveryType.CLIENT_UPDATE, TARGET_ID, "d-rollout"));
        request = DeliveryRequest.<TestPayload>builder()
                .type(DeliveryType.CLIENT_UPDATE)
                .targetId(TARGET_ID)
                .audience(DeliveryAudience.EVERY_MACHINE)
                .payload(payload)
                .build();
    }

    @Test
    void record_requestForEveryMachine_rolloutSavedUnderTheTenantWithOneSequence() {
        // setup
        when(tenants.getTenantId()).thenReturn(TENANT_ID);
        when(sequences.next()).thenReturn(SEQUENCE);

        // execution
        recorder.record(request);

        // verifications
        verify(repository).save(rolloutCaptor.capture());
        MachineDeliveryRollout rollout = rolloutCaptor.getValue();
        assertThat(rollout.getId()).isEqualTo("t-1:CLIENT_UPDATE:openframe-client");
        assertThat(rollout.getType()).isEqualTo(DeliveryType.CLIENT_UPDATE);
        assertThat(rollout.getTargetId()).isEqualTo(TARGET_ID);
        assertThat(rollout.getSequence()).isEqualTo(SEQUENCE);
        assertThat(rollout.getStatus()).isEqualTo(DeliveryRolloutStatus.RUNNING);
        assertThat(rollout.getCursor()).isEqualTo(DeliveryRolloutRecorder.BEFORE_FIRST_MACHINE);
        assertThat(rollout.getDispatched()).isZero();
        assertThat(rollout.getStartedAt()).isNotNull();
        assertThat(rollout.getPayloadJson()).contains("1.5.11");
        verify(metrics).recordRolloutStarted(DeliveryType.CLIENT_UPDATE);
    }

    @Test
    void record_requestOfAnAuditedAction_linkToItsEventSavedOnTheRollout() {
        // setup
        DeliveryRequest<TestPayload> linked = request.toBuilder()
                .parentEventId("event-parent")
                .rootEventId("event-root")
                .build();
        when(tenants.getTenantId()).thenReturn(TENANT_ID);

        // execution
        recorder.record(linked);

        // verifications
        verify(repository).save(rolloutCaptor.capture());
        MachineDeliveryRollout rollout = rolloutCaptor.getValue();
        assertThat(rollout.getParentEventId()).isEqualTo("event-parent");
        assertThat(rollout.getRootEventId()).isEqualTo("event-root");
    }

    @Test
    void record_sameBodyWhileTheRolloutRuns_repeatIgnoredNothingRestarted() {
        // setup
        when(tenants.getTenantId()).thenReturn(TENANT_ID);
        recorder.record(request);
        verify(repository).save(rolloutCaptor.capture());
        MachineDeliveryRollout running = rolloutCaptor.getValue();
        when(repository.findById(running.getId())).thenReturn(Optional.of(running));
        TestPayload again = new TestPayload();
        again.setValue("1.5.11");
        again.setDelivery(new DeliveryRef(DeliveryType.CLIENT_UPDATE, TARGET_ID, "d-rollout-retry"));
        DeliveryRequest<TestPayload> retry = request.toBuilder().payload(again).build();

        // execution
        recorder.record(retry);

        // verifications
        verify(repository, times(1)).save(any());
        verify(sequences, times(1)).next();
        verify(metrics, times(1)).recordRolloutStarted(DeliveryType.CLIENT_UPDATE);
    }

    @Test
    void record_anotherBodyWhileTheRolloutRuns_newOrderTakesTheRolloutOver() {
        // setup
        when(tenants.getTenantId()).thenReturn(TENANT_ID);
        when(sequences.next()).thenReturn(SEQUENCE, SEQUENCE + 1);
        recorder.record(request);
        verify(repository).save(rolloutCaptor.capture());
        MachineDeliveryRollout running = rolloutCaptor.getValue();
        when(repository.findById(running.getId())).thenReturn(Optional.of(running));
        TestPayload newer = new TestPayload();
        newer.setValue("1.5.12");
        newer.setDelivery(new DeliveryRef(DeliveryType.CLIENT_UPDATE, TARGET_ID, "d-rollout-2"));

        // execution
        recorder.record(request.toBuilder().payload(newer).build());

        // verifications
        verify(repository, times(2)).save(rolloutCaptor.capture());
        MachineDeliveryRollout replaced = rolloutCaptor.getValue();
        assertThat(replaced.getSequence()).isEqualTo(SEQUENCE + 1);
        assertThat(replaced.getBodyHash()).isNotEqualTo(running.getBodyHash());
        assertThat(replaced.getPayloadJson()).contains("1.5.12");
    }

    @Test
    void record_sameBodyAfterTheRolloutFinished_newRollout() {
        // setup
        when(tenants.getTenantId()).thenReturn(TENANT_ID);
        when(sequences.next()).thenReturn(SEQUENCE, SEQUENCE + 1);
        recorder.record(request);
        verify(repository).save(rolloutCaptor.capture());
        MachineDeliveryRollout finished = rolloutCaptor.getValue();
        finished.setStatus(DeliveryRolloutStatus.DONE);
        when(repository.findById(finished.getId())).thenReturn(Optional.of(finished));

        // execution
        recorder.record(request);

        // verifications
        verify(repository, times(2)).save(any());
        verify(metrics, times(2)).recordRolloutStarted(DeliveryType.CLIENT_UPDATE);
    }
}
