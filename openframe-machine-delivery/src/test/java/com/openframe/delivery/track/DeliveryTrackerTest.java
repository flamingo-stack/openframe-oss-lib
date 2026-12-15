package com.openframe.delivery.track;

import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.repository.delivery.MachineDeliveryRepository;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.PolicyOverride;
import com.openframe.delivery.config.DeliveryTestPolicies;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.delivery.spec.DeliverySpec;
import com.openframe.delivery.spec.DeliverySpecRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.openframe.delivery.config.DeliveryTestPolicies.RESULT_TIMEOUT;
import static com.openframe.delivery.config.DeliveryTestPolicies.TTL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryTrackerTest {

    private static final String MACHINE_ID = "mach-42";
    private static final String TARGET_ID = "fleetmdm-agent";
    private static final String DELIVERY_ID = DeliveryId.of(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID);
    private static final String OTHER_MACHINE_ID = "mach-43";
    private static final String OTHER_DELIVERY_ID =
            DeliveryId.of(DeliveryType.TOOL_INSTALLATION, TARGET_ID, OTHER_MACHINE_ID);
    private static final String DISPATCH_ID = "d-1";
    private static final String ERROR = "download failed";
    private static final String REASON = "request revoked";
    private static final long SPEC_RESULT_TIMEOUT = 1800L;
    private static final long CONFIGURED_RESULT_TIMEOUT = 900L;
    private static final long ONE_DAY_SECONDS = 86_400L;
    private static final int ONE_ATTEMPT = 1;
    private static final Instant DISPATCHED_AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final DeliveryRef REF = new DeliveryRef(DeliveryType.TOOL_INSTALLATION, TARGET_ID, DISPATCH_ID);

    @Mock private MachineDeliveryRepository repository;
    @Mock private DeliveryCloser closer;
    @Mock private DeliverySpecRegistry deliverySpecRegistry;
    @Mock private DeliverySpec<DeliverySeed, DeliveryPayload> deliverySpec;
    @Mock private ApplicationEventPublisher eventPublisher;

    @Captor private ArgumentCaptor<Instant> atCaptor;
    @Captor private ArgumentCaptor<Instant> untilCaptor;

    private DeliveryTracker tracker;

    @BeforeEach
    void setUp() {
        tracker = new DeliveryTracker(repository, DeliveryTestPolicies.properties(), closer, deliverySpecRegistry, eventPublisher);
    }

    @Test
    void acknowledge_ref_unackedRowMarkedAckedWithResultDeadline() {
        // setup
        when(repository.markAcked(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.UNACKED), atCaptor.capture(), untilCaptor.capture())).thenReturn(true);

        // execution
        tracker.acknowledge(REF, MACHINE_ID);

        // verifications
        Instant ackedAt = atCaptor.getValue();
        assertThat(untilCaptor.getValue()).isEqualTo(ackedAt.plusSeconds(RESULT_TIMEOUT));
    }

    @Test
    void acknowledge_specSetsItsOwnTimeout_resultDeadlineFromTheSpec() {
        // setup
        doReturn(Optional.of(deliverySpec)).when(deliverySpecRegistry).find(DeliveryType.TOOL_INSTALLATION);
        when(deliverySpec.getResultTimeoutSeconds()).thenReturn(SPEC_RESULT_TIMEOUT);
        when(repository.markAcked(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.UNACKED), atCaptor.capture(), untilCaptor.capture())).thenReturn(true);

        // execution
        tracker.acknowledge(REF, MACHINE_ID);

        // verifications
        Instant ackedAt = atCaptor.getValue();
        assertThat(untilCaptor.getValue()).isEqualTo(ackedAt.plusSeconds(SPEC_RESULT_TIMEOUT));
    }

    @Test
    void acknowledge_timeoutSetForTheTypeInConfig_configWinsOverTheSpec() {
        // setup
        DeliveryProperties properties = DeliveryTestPolicies.properties();
        PolicyOverride configured = new PolicyOverride();
        configured.setResultTimeoutSeconds(CONFIGURED_RESULT_TIMEOUT);
        properties.getTypes().put(DeliveryType.TOOL_INSTALLATION, configured);
        DeliveryTracker configuredTracker = new DeliveryTracker(repository, properties, closer, deliverySpecRegistry, eventPublisher);
        when(repository.markAcked(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.UNACKED), atCaptor.capture(), untilCaptor.capture())).thenReturn(true);

        // execution
        configuredTracker.acknowledge(REF, MACHINE_ID);

        // verifications
        Instant ackedAt = atCaptor.getValue();
        assertThat(untilCaptor.getValue()).isEqualTo(ackedAt.plusSeconds(CONFIGURED_RESULT_TIMEOUT));
        verifyNoInteractions(deliverySpecRegistry);
    }

    @Test
    void acknowledge_ref_noUnackedRow_nothingElseTouched() {
        // setup
        when(repository.markAcked(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.UNACKED), any(Instant.class), any(Instant.class))).thenReturn(false);

        // execution
        tracker.acknowledge(REF, MACHINE_ID);

        // verifications
        verifyNoInteractions(closer);
    }

    @Test
    void acknowledge_byKey_currentDispatchOfTheRowAcknowledged() {
        // setup
        when(repository.findByIdOnPrimary(DELIVERY_ID)).thenReturn(Optional.of(row()));
        when(repository.markAcked(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.UNACKED), any(Instant.class), any(Instant.class))).thenReturn(true);

        // execution
        tracker.acknowledge(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID);

        // verifications
        verify(repository).markAcked(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.UNACKED), any(Instant.class), any(Instant.class));
    }

    @Test
    void acknowledge_byKey_noRow_nothingMarked() {
        // setup
        when(repository.findByIdOnPrimary(DELIVERY_ID)).thenReturn(Optional.empty());

        // execution
        tracker.acknowledge(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID);

        // verifications
        verify(repository, never()).markAcked(any(), any(), any(), any(), any());
        verifyNoInteractions(closer);
    }

    @Test
    void done_ref_openOrFailedRowMarkedDoneWithTtlExpiry() {
        // setup
        when(repository.markDone(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.COMPLETABLE), atCaptor.capture(), untilCaptor.capture())).thenReturn(true);

        // execution
        tracker.done(REF, MACHINE_ID);

        // verifications
        Instant finishedAt = atCaptor.getValue();
        assertThat(untilCaptor.getValue()).isEqualTo(finishedAt.plusSeconds(TTL));
    }

    @Test
    void done_ref_rowMarkedDone_deliveryDoneEventPublished() {
        // setup
        when(repository.markDone(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.COMPLETABLE), any(Instant.class), any(Instant.class))).thenReturn(true);

        // execution
        tracker.done(REF, MACHINE_ID);

        // verifications
        verify(eventPublisher).publishEvent(new DeliveryDoneEvent(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID));
    }

    @Test
    void done_ref_noRowForTheDispatch_noEventPublished() {
        // setup
        when(repository.markDone(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.COMPLETABLE), any(Instant.class), any(Instant.class))).thenReturn(false);

        // execution
        tracker.done(REF, MACHINE_ID);

        // verifications
        verifyNoInteractions(eventPublisher, closer);
    }

    @Test
    void done_byKey_currentDispatchOfTheRowMarkedDone() {
        // setup
        when(repository.findByIdOnPrimary(DELIVERY_ID)).thenReturn(Optional.of(row()));
        when(repository.markDone(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.COMPLETABLE), any(Instant.class), any(Instant.class))).thenReturn(true);

        // execution
        tracker.done(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID);

        // verifications
        verify(repository).markDone(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.COMPLETABLE), any(Instant.class), any(Instant.class));
    }

    @Test
    void done_byKey_rowMarkedDone_deliveryDoneEventPublished() {
        // setup
        when(repository.findByIdOnPrimary(DELIVERY_ID)).thenReturn(Optional.of(row()));
        when(repository.markDone(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.COMPLETABLE), any(Instant.class), any(Instant.class))).thenReturn(true);

        // execution
        tracker.done(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID);

        // verifications
        verify(eventPublisher).publishEvent(new DeliveryDoneEvent(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID));
    }

    @Test
    void done_byKey_noRow_nothingMarkedOrPublished() {
        // setup
        when(repository.findByIdOnPrimary(DELIVERY_ID)).thenReturn(Optional.empty());

        // execution
        tracker.done(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID);

        // verifications
        verify(repository, never()).markDone(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.COMPLETABLE), any(Instant.class), any(Instant.class));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void done_byKey_rowAlreadyClosedDone_secondCloseChangesNothing() {
        // setup
        when(repository.findByIdOnPrimary(DELIVERY_ID)).thenReturn(Optional.of(row()));
        when(repository.markDone(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.COMPLETABLE), any(Instant.class), any(Instant.class))).thenReturn(false);

        // execution
        tracker.done(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID);

        // verifications
        verify(repository).markDone(eq(DELIVERY_ID), eq(DISPATCH_ID), eq(DeliveryStatus.COMPLETABLE), any(Instant.class), any(Instant.class));
        verifyNoInteractions(closer);
    }

    @Test
    void fail_agentReportedError_closerAsked() {
        // execution
        tracker.fail(REF, MACHINE_ID, ERROR);

        // verifications
        verify(closer).failReported(eq(DeliveryType.TOOL_INSTALLATION), eq(TARGET_ID), eq(MACHINE_ID), eq(DISPATCH_ID), eq(ERROR), any(Instant.class));
    }

    @Test
    void cancel_byKey_openRowCancelledWithTheReason() {
        // setup
        MachineDelivery row = row();
        when(repository.findByIdOnPrimary(DELIVERY_ID)).thenReturn(Optional.of(row));

        // execution
        tracker.cancel(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID, REASON);

        // verifications
        verify(closer).cancel(eq(row), eq(DeliveryStatus.OPEN), eq(REASON), any(Instant.class));
    }

    @Test
    void cancel_byKey_noRow_nothingCancelled() {
        // setup
        when(repository.findByIdOnPrimary(DELIVERY_ID)).thenReturn(Optional.empty());

        // execution
        tracker.cancel(DeliveryType.TOOL_INSTALLATION, TARGET_ID, MACHINE_ID, REASON);

        // verifications
        verifyNoInteractions(closer);
    }

    @Test
    void findAll_machinesOfOneTarget_rowsReadInOneGoByTheirDeliveryIds() {
        // setup
        List<String> machineIds = List.of(MACHINE_ID, OTHER_MACHINE_ID);
        List<String> deliveryIds = List.of(DELIVERY_ID, OTHER_DELIVERY_ID);
        MachineDelivery row = row();
        List<MachineDelivery> rows = List.of(row);
        when(repository.findAllById(deliveryIds)).thenReturn(rows);

        // execution
        List<MachineDelivery> found = tracker.findAll(DeliveryType.TOOL_INSTALLATION, TARGET_ID, machineIds);

        // verifications
        assertThat(found).containsExactly(row);
    }

    @Test
    void findAll_noMachines_emptyWithoutARead() {
        // setup
        List<String> noMachineIds = List.of();

        // execution
        List<MachineDelivery> found = tracker.findAll(DeliveryType.TOOL_INSTALLATION, TARGET_ID, noMachineIds);

        // verifications
        assertThat(found).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test
    void wake_rowWaitingForTheMachine_dueNowUnderTheAttemptRead() {
        // setup
        Instant before = Instant.now();
        MachineDelivery waiting = row();
        waiting.setDispatchedAt(DISPATCHED_AT);
        waiting.setAttempts(ONE_ATTEMPT);
        waiting.setDueAt(before.plusSeconds(ONE_DAY_SECONDS));
        when(repository.findByMachineIdAndStatus(MACHINE_ID, DeliveryStatus.PENDING)).thenReturn(List.of(waiting));

        // execution
        tracker.wake(MACHINE_ID);

        // verifications
        verify(repository).markDue(eq(DELIVERY_ID), eq(DeliveryStatus.UNACKED), eq(DISPATCHED_AT), eq(ONE_ATTEMPT), atCaptor.capture());
        Instant after = Instant.now();
        assertThat(atCaptor.getValue())
                .isAfterOrEqualTo(before)
                .isBeforeOrEqualTo(after);
    }

    @Test
    void wake_rowAlreadyDue_stampedTooSoAParkUnderwayMissesIt() {
        // setup
        Instant before = Instant.now();
        MachineDelivery due = row();
        due.setDispatchedAt(DISPATCHED_AT);
        due.setDueAt(before.minusSeconds(1));
        when(repository.findByMachineIdAndStatus(MACHINE_ID, DeliveryStatus.PENDING)).thenReturn(List.of(due));

        // execution
        tracker.wake(MACHINE_ID);

        // verifications
        verify(repository).markDue(eq(DELIVERY_ID), eq(DeliveryStatus.UNACKED), eq(DISPATCHED_AT), eq(0), atCaptor.capture());
        assertThat(atCaptor.getValue()).isAfterOrEqualTo(before);
    }

    @Test
    void wake_nothingPendingForTheMachine_nothingWritten() {
        // setup
        when(repository.findByMachineIdAndStatus(MACHINE_ID, DeliveryStatus.PENDING)).thenReturn(List.of());

        // execution
        tracker.wake(MACHINE_ID);

        // verifications
        verify(repository, never()).markDue(anyString(), anySet(), any(Instant.class), anyInt(), any(Instant.class));
    }

    private static MachineDelivery row() {
        return MachineDelivery.builder()
                .id(DELIVERY_ID)
                .type(DeliveryType.TOOL_INSTALLATION)
                .targetId(TARGET_ID)
                .machineId(MACHINE_ID)
                .dispatchId(DISPATCH_ID)
                .status(DeliveryStatus.PENDING)
                .build();
    }
}
