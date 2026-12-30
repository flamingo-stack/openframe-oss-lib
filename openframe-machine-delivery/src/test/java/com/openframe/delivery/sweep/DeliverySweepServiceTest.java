package com.openframe.delivery.sweep;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.repository.delivery.MachineDeliveryRepository;
import com.openframe.data.repository.delivery.RerunPublication;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.PolicyOverride;
import com.openframe.delivery.dispatch.DeliveryPayloadJson;
import com.openframe.delivery.dispatch.DeliveryPayloadStore;
import com.openframe.delivery.dispatch.DeliveryPublisher;
import com.openframe.delivery.track.DeliveryCloser;
import com.openframe.delivery.config.DeliveryTestPolicies;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.spec.DeliverySpec;
import com.openframe.delivery.spec.DeliverySpecRegistry;
import com.openframe.delivery.spec.TestPayload;
import com.openframe.delivery.spec.TestSeed;
import com.openframe.delivery.track.DeliveryId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static com.openframe.delivery.config.DeliveryTestPolicies.ACK_THRESHOLD;
import static com.openframe.delivery.config.DeliveryTestPolicies.BACKOFF_MULTIPLIER;
import static com.openframe.delivery.config.DeliveryTestPolicies.BATCH_SIZE;
import static com.openframe.delivery.config.DeliveryTestPolicies.MAX_ATTEMPTS;
import static com.openframe.delivery.config.DeliveryTestPolicies.MAX_RETRY_INTERVAL;
import static org.assertj.core.api.Assertions.assertThat;
import static java.util.stream.Collectors.toSet;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliverySweepServiceTest {

    private static final String MACHINE_ID = "mach-42";
    private static final String OTHER_MACHINE_ID = "mach-43";
    private static final String SUBJECT = "machine.mach-42.test";
    private static final String TARGET_ID = "fleetmdm-agent";
    private static final String PAYLOAD_JSON = "{\"value\":\"fleetmdm-agent\"}";
    private static final String CORRUPT_JSON = "not-json";
    private static final String OLD_DISPATCH_ID = "d-0";
    private static final String PAYLOAD_ID = "tenant-1:TOOL_INSTALLATION:abc";
    private static final int SEQUENCE = 7;
    private static final String RERUN_PAYLOAD_JSON = "{\"value\":\"fleetmdm-agent\",\"delivery\":{\"type\":\"TOOL_INSTALLATION\",\"targetId\":\"fleetmdm-agent\",\"dispatchId\":\"d-0\"}}";
    private static final long TWO_DAYS_SECONDS = 172_800L;
    private static final long THIRTY_DAYS_SECONDS = 2_592_000L;
    private static final long ONE_HOUR_SECONDS = 3_600L;
    private static final long FIRST_RETRY_DELAY = (long) (ACK_THRESHOLD * BACKOFF_MULTIPLIER);
    private static final long CLOCK_SLACK_SECONDS = 5L;
    private static final int MANY_ATTEMPTS_ALLOWED = 10;
    private static final int ATTEMPTS_PAST_CAP = 5;
    private static final int NO_ATTEMPTS = 0;
    private static final int OFFLINE_MACHINES_PER_QUERY = 100;
    private static final int MANY_OFFLINE_MACHINES = 150;

    @Mock private MachineDeliveryRepository repository;
    @Mock private DeliveryPayloadStore payloads;
    @Mock private MachineOnlineStatus machineOnlineStatus;
    @Mock private DeliverySpecRegistry registry;
    @Mock private DeliveryCloser closer;
    @Mock private DeliveryMetrics metrics;
    @Mock private DeliverySpec<TestSeed, TestPayload> spec;
    @Mock private DeliveryPublisher publisher;

    @Captor private ArgumentCaptor<TestPayload> payloadCaptor;
    @Captor private ArgumentCaptor<Instant> dueAtCaptor;
    @Captor private ArgumentCaptor<RerunPublication> publicationCaptor;
    @Captor private ArgumentCaptor<Collection<String>> machineIdsCaptor;

    private DeliverySweepService service;

    private DeliveryProperties properties;
    private MachineDelivery delivery;
    private Instant dispatchedAt;

    @BeforeEach
    void setUp() {
        lenient().when(spec.wireForm(any())).thenAnswer(invocation -> invocation.getArgument(0));
        dispatchedAt = Instant.now().minusSeconds(ACK_THRESHOLD * 2);
        delivery = row(MACHINE_ID, PAYLOAD_JSON);
        properties = DeliveryTestPolicies.properties();
        service = new DeliverySweepService(repository, payloads, machineOnlineStatus, registry, properties, closer, metrics, publisher, new DeliveryPayloadJson(new JsonMapper()), new RetryBackoff());
    }

    @Test
    void retryPending_onlineWithAttemptsLeft_publishedThenCountedWithBackoff() {
        // setup
        Instant before = Instant.now();
        stubDue(delivery);
        stubMachineOnline();
        stubSpec();
        when(repository.markRepublished(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), eq(NO_ATTEMPTS), dueAtCaptor.capture())).thenReturn(true);

        // execution
        service.retryPending();

        // verifications
        verify(publisher).publish(eq(SUBJECT), payloadCaptor.capture());
        assertThat(payloadCaptor.getValue().getValue()).isEqualTo(TARGET_ID);
        assertThat(dueAtCaptor.getValue())
                .isAfterOrEqualTo(before.plusSeconds(FIRST_RETRY_DELAY))
                .isBefore(before.plusSeconds(FIRST_RETRY_DELAY + CLOCK_SLACK_SECONDS));
        verify(metrics).recordRetried(DeliveryType.TOOL_INSTALLATION);
        verifyNoInteractions(closer);
    }

    @Test
    void retryPending_manyAttemptsBehind_backoffCappedAtMaxRetryInterval() {
        // setup
        Instant before = Instant.now();
        properties.getDefaults().setMaxAttempts(MANY_ATTEMPTS_ALLOWED);
        delivery.setAttempts(ATTEMPTS_PAST_CAP);
        stubDue(delivery);
        stubMachineOnline();
        stubSpec();
        when(repository.markRepublished(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), eq(ATTEMPTS_PAST_CAP), dueAtCaptor.capture())).thenReturn(true);

        // execution
        service.retryPending();

        // verifications
        assertThat(dueAtCaptor.getValue())
                .isAfterOrEqualTo(before.plusSeconds(MAX_RETRY_INTERVAL))
                .isBefore(before.plusSeconds(MAX_RETRY_INTERVAL + CLOCK_SLACK_SECONDS));
    }

    @Test
    void retryPending_publishThrows_attemptNotCountedRowPostponedWithoutErrorCount() {
        // setup
        Instant before = Instant.now();
        stubDue(delivery);
        stubMachineOnline();
        stubSpec();
        doThrow(new IllegalStateException("nats down")).when(publisher).publish(eq(SUBJECT), any(TestPayload.class));

        // execution
        service.retryPending();

        // verifications
        verify(repository, never()).markRepublished(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), eq(NO_ATTEMPTS), any(Instant.class));
        verify(repository).postpone(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), dueAtCaptor.capture());
        assertThat(dueAtCaptor.getValue())
                .isAfterOrEqualTo(before.plusSeconds(MAX_RETRY_INTERVAL))
                .isBefore(before.plusSeconds(MAX_RETRY_INTERVAL + CLOCK_SLACK_SECONDS));
        verify(metrics).recordPublishFailed(DeliveryType.TOOL_INSTALLATION);
        verify(metrics, never()).recordRowError();
        verify(metrics, never()).recordRetried(DeliveryType.TOOL_INSTALLATION);
        verifyNoInteractions(closer);
    }

    @Test
    void retryPending_rowPointingAtAStoredBody_bodyReadAndTheRowsDeliveryBlockStamped() {
        // setup
        delivery.setPayloadJson(null);
        delivery.setPayloadId(PAYLOAD_ID);
        delivery.setDispatchId(OLD_DISPATCH_ID);
        delivery.setSequence(SEQUENCE);
        when(payloads.find(PAYLOAD_ID)).thenReturn(Optional.of(PAYLOAD_JSON));
        stubDue(delivery);
        stubMachineOnline();
        stubSpec();
        when(repository.markRepublished(any(), any(), any(), any(Integer.class), any())).thenReturn(true);

        // execution
        service.retryPending();

        // verifications
        verify(publisher).publish(eq(SUBJECT), payloadCaptor.capture());
        TestPayload published = payloadCaptor.getValue();
        assertThat(published.getValue()).isEqualTo(TARGET_ID);
        assertThat(published.getDelivery().getType()).isEqualTo(DeliveryType.TOOL_INSTALLATION);
        assertThat(published.getDelivery().getTargetId()).isEqualTo(TARGET_ID);
        assertThat(published.getDelivery().getDispatchId()).isEqualTo(OLD_DISPATCH_ID);
        assertThat(published.getDelivery().getSequence()).isEqualTo(SEQUENCE);
    }

    @Test
    void retryPending_storedBodyGone_errorCountedAndRowPostponed() {
        // setup
        delivery.setPayloadJson(null);
        delivery.setPayloadId(PAYLOAD_ID);
        when(payloads.find(PAYLOAD_ID)).thenReturn(Optional.empty());
        stubDue(delivery);
        stubMachineOnline();
        doReturn(spec).when(registry).require(DeliveryType.TOOL_INSTALLATION);
        when(spec.getPayloadClass()).thenReturn(TestPayload.class);

        // execution
        service.retryPending();

        // verifications
        verifyNoInteractions(publisher);
        verify(repository).postponeAfterError(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), any(Instant.class));
        verify(metrics).recordRowError();
    }

    @Test
    void retryPending_typeWithoutSpec_errorCountedAndRowPostponed() {
        // setup
        stubDue(delivery);
        stubMachineOnline();
        when(registry.require(DeliveryType.TOOL_INSTALLATION))
                .thenThrow(new IllegalArgumentException("No spec registered for delivery type: TOOL_INSTALLATION"));

        // execution
        service.retryPending();

        // verifications
        verify(repository).postponeAfterError(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), any(Instant.class));
        verify(metrics).recordRowError();
        verifyNoInteractions(closer, spec);
    }

    @Test
    void retryPending_errorsReachMaxAttempts_failedError() {
        // setup
        delivery.setErrors(MAX_ATTEMPTS - 1);
        stubDue(delivery);
        stubMachineOnline();
        when(registry.require(DeliveryType.TOOL_INSTALLATION))
                .thenThrow(new IllegalArgumentException("No spec registered for delivery type: TOOL_INSTALLATION"));

        // execution
        service.retryPending();

        // verifications
        verify(closer).fail(eq(delivery), eq(DeliveryFailure.ERROR), eq(DeliveryStatus.UNACKED), any(Instant.class));
        verify(repository, never()).postponeAfterError(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), any(Instant.class));
    }

    @Test
    void retryPending_rowMovedOnWhilePublishing_publishedButNotCounted() {
        // setup
        stubDue(delivery);
        stubMachineOnline();
        stubSpec();
        when(repository.markRepublished(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), eq(NO_ATTEMPTS), any(Instant.class))).thenReturn(false);

        // execution
        service.retryPending();

        // verifications
        verify(publisher).publish(eq(SUBJECT), any(TestPayload.class));
        verify(metrics, never()).recordRetried(DeliveryType.TOOL_INSTALLATION);
        verifyNoInteractions(closer);
    }

    @Test
    void retryPending_onlineAttemptsExhausted_failedExhaustedOnlyIfStillUnacked() {
        // setup
        delivery.setAttempts(MAX_ATTEMPTS);
        stubDue(delivery);
        stubMachineOnline();

        // execution
        service.retryPending();

        // verifications
        verify(closer).fail(eq(delivery), eq(DeliveryFailure.EXHAUSTED), eq(DeliveryStatus.UNACKED), any(Instant.class));
        verifyNoInteractions(metrics);
    }

    @Test
    void retryPending_onlyOfflineMachinesWaiting_nothingReadFromThePrimaryOrWritten() {
        // setup
        stubWaiting(MACHINE_ID);
        when(machineOnlineStatus.online(Set.of(MACHINE_ID))).thenReturn(Set.of());

        // execution
        service.retryPending();

        // verifications
        verify(repository, never()).findDueOfMachines(any(DeliveryStatus.class), anySet(), anyCollection(), any(Instant.class), any(Integer.class));
        verify(repository, never()).postpone(any(String.class), anySet(), any(Instant.class), any(Instant.class));
        verifyNoInteractions(closer, metrics, publisher);
    }

    @Test
    void retryPending_onlineMachineInAStatusTheTypeDoesNotReach_cancelled() {
        // setup
        stubDue(delivery);
        stubMachine(DeviceStatus.PENDING_DELETION, true);

        // execution
        service.retryPending();

        // verifications
        verify(closer).cancel(eq(delivery), eq(DeliveryStatus.UNACKED), any(String.class), any(Instant.class));
        verifyNoInteractions(publisher, metrics);
    }

    @Test
    void closeOffline_offlineWithinWindow_rowLeftAsItIs() {
        // setup
        stubOfflineDue(DeviceStatus.OFFLINE, delivery);

        // execution
        service.closeOffline();

        // verifications
        verify(repository, never()).postpone(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), any(Instant.class));
        verify(metrics).recordWaitingOffline(1);
        verifyNoInteractions(closer, publisher);
    }

    @Test
    void closeOffline_reconnectWindowOver_failedOffline() {
        // setup
        Instant twoDaysAgo = Instant.now().minusSeconds(TWO_DAYS_SECONDS);
        delivery.setDispatchedAt(twoDaysAgo);
        stubOfflineDue(DeviceStatus.OFFLINE, delivery);

        // execution
        service.closeOffline();

        // verifications
        verify(closer).fail(eq(delivery), eq(DeliveryFailure.OFFLINE), eq(DeliveryStatus.UNACKED), any(Instant.class));
        verify(repository, never()).postpone(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(twoDaysAgo), any(Instant.class));
    }

    @Test
    void closeOffline_skipBehavior_cancelledNotFailed() {
        // setup
        properties.getDefaults().setOfflineBehavior(DeliveryOfflineBehavior.SKIP);
        stubOfflineDue(DeviceStatus.OFFLINE, delivery);

        // execution
        service.closeOffline();

        // verifications
        verify(closer).cancel(eq(delivery), eq(DeliveryStatus.UNACKED), any(String.class), any(Instant.class));
        verify(closer, never()).fail(eq(delivery), any(DeliveryFailure.class), eq(DeliveryStatus.UNACKED), any(Instant.class));
    }

    @Test
    void closeOffline_machineDeleted_cancelled() {
        // setup
        stubOfflineDue(DeviceStatus.DELETED, delivery);

        // execution
        service.closeOffline();

        // verifications
        verify(closer).cancel(eq(delivery), eq(DeliveryStatus.UNACKED), any(String.class), any(Instant.class));
    }

    @Test
    void closeOffline_machineLeavingAndTypeDoesNotReachIt_cancelled() {
        // setup
        stubOfflineDue(DeviceStatus.PENDING_DELETION, delivery);

        // execution
        service.closeOffline();

        // verifications
        verify(closer).cancel(eq(delivery), eq(DeliveryStatus.UNACKED), any(String.class), any(Instant.class));
    }

    @Test
    void closeOffline_machineLeavingAndTypeReachesIt_leftForTheMachine() {
        // setup
        stubOfflineDue(DeviceStatus.PENDING_DELETION, delivery);
        when(spec.getDeliverableStatuses()).thenReturn(EnumSet.complementOf(EnumSet.of(DeviceStatus.DELETED)));

        // execution
        service.closeOffline();

        // verifications
        verify(repository, never()).postpone(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), any(Instant.class));
        verifyNoInteractions(closer);
    }

    @Test
    void closeOffline_nothingWaiting_machinesNotLookedUp() {
        // setup
        stubWaiting();

        // execution
        service.closeOffline();

        // verifications
        verify(metrics).recordWaitingOffline(0);
        verifyNoInteractions(machineOnlineStatus, closer);
    }

    @Test
    void closeOffline_onlineMachineAmongTheWaiting_onlyTheOfflineOnesQueried() {
        // setup
        stubWaiting(MACHINE_ID, OTHER_MACHINE_ID);
        when(machineOnlineStatus.online(Set.of(MACHINE_ID, OTHER_MACHINE_ID))).thenReturn(Set.of(MACHINE_ID));

        // execution
        service.closeOffline();

        // verifications
        verify(repository).findDueOfMachines(eq(DeliveryStatus.PENDING), anySet(), eq(List.of(OTHER_MACHINE_ID)), any(Instant.class));
        verify(metrics).recordWaitingOffline(0);
    }

    @Test
    void closeOffline_moreMachinesThanOneQueryTakes_queriedInChunks() {
        // setup
        Set<String> waiting = IntStream.range(0, MANY_OFFLINE_MACHINES).mapToObj(index -> "mach-" + index).collect(toSet());
        stubWaiting(waiting);
        when(machineOnlineStatus.online(waiting)).thenReturn(Set.of());

        // execution
        service.closeOffline();

        // verifications
        verify(repository, times(2)).findDueOfMachines(eq(DeliveryStatus.PENDING), anySet(), machineIdsCaptor.capture(), any(Instant.class));
        assertThat(machineIdsCaptor.getAllValues())
                .extracting(Collection::size)
                .containsExactly(OFFLINE_MACHINES_PER_QUERY, MANY_OFFLINE_MACHINES - OFFLINE_MACHINES_PER_QUERY);
        verify(metrics).recordWaitingOffline(0);
    }

    @Test
    void retryPendingFast_offlineWithinWindow_rowLeftAsItIs() {
        // setup
        stubFastDue(delivery);
        stubMachineNotOnline();

        // execution
        service.retryPendingFast();

        // verifications
        verify(repository, never()).postpone(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), any(Instant.class));
        verifyNoInteractions(closer, publisher);
    }

    @Test
    void retryPendingFast_offlineWithSkipBehavior_cancelledAtOnce() {
        // setup
        properties.getDefaults().setOfflineBehavior(DeliveryOfflineBehavior.SKIP);
        stubFastDue(delivery);
        stubMachineNotOnline();

        // execution
        service.retryPendingFast();

        // verifications
        verify(closer).cancel(eq(delivery), eq(DeliveryStatus.UNACKED), any(String.class), any(Instant.class));
        verify(repository, never()).postpone(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), any(Instant.class));
    }

    @Test
    void retryPending_oneRowCorrupt_corruptCountedAndPostponedOtherRepublished() {
        // setup
        MachineDelivery corrupt = row(OTHER_MACHINE_ID, CORRUPT_JSON);
        stubDue(corrupt, delivery);
        Set<String> both = Set.of(OTHER_MACHINE_ID, MACHINE_ID);
        when(machineOnlineStatus.statuses(both)).thenReturn(Map.of(OTHER_MACHINE_ID, DeviceStatus.ONLINE, MACHINE_ID, DeviceStatus.ONLINE));
        when(machineOnlineStatus.online(both)).thenReturn(both);
        when(spec.getDeliverableStatuses()).thenReturn(EnumSet.of(DeviceStatus.ONLINE, DeviceStatus.OFFLINE, DeviceStatus.PENDING));
        stubSpec();
        when(repository.markRepublished(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), eq(NO_ATTEMPTS), any(Instant.class))).thenReturn(true);

        // execution
        service.retryPending();

        // verifications
        verify(repository).postponeAfterError(eq(corrupt.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), any(Instant.class));
        verify(publisher).publish(eq(SUBJECT), payloadCaptor.capture());
        assertThat(payloadCaptor.getValue().getValue()).isEqualTo(TARGET_ID);
        verify(spec, never()).subject(OTHER_MACHINE_ID);
        verify(metrics).recordRetried(DeliveryType.TOOL_INSTALLATION);
        verify(metrics).recordRowError();
    }

    @Test
    void retryPendingFast_typeWithFastSweep_itsDueRowsRepublished() {
        // setup
        PolicyOverride fast = new PolicyOverride();
        fast.setFastSweep(true);
        properties.setTypes(Map.of(DeliveryType.TOOL_INSTALLATION, fast));
        properties.setEnabled(Map.of(DeliveryType.TOOL_INSTALLATION, true));
        when(repository.findDue(eq(DeliveryStatus.PENDING), eq(Set.of(DeliveryType.TOOL_INSTALLATION)), any(Instant.class), eq(BATCH_SIZE))).thenReturn(List.of(delivery));
        stubMachineOnline();
        stubSpec();
        when(repository.markRepublished(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), eq(NO_ATTEMPTS), any(Instant.class))).thenReturn(true);

        // execution
        service.retryPendingFast();

        // verifications
        verify(publisher).publish(eq(SUBJECT), any(TestPayload.class));
        verify(repository, never()).findDueMachineIds(any(DeliveryStatus.class), any(Instant.class));
    }

    @Test
    void retryPending_rerunNotYetPublished_newDispatchStoredThenPublished() {
        // setup
        delivery.setReruns(1);
        delivery.setPayloadJson(RERUN_PAYLOAD_JSON);
        stubDue(delivery);
        stubMachineOnline();
        stubSpec();
        when(repository.markRerunPublished(publicationCaptor.capture())).thenReturn(true);

        // execution
        service.retryPending();

        // verifications
        InOrder storedFirst = inOrder(repository, publisher);
        storedFirst.verify(repository).markRerunPublished(any(RerunPublication.class));
        storedFirst.verify(publisher).publish(eq(SUBJECT), payloadCaptor.capture());
        String dispatchId = payloadCaptor.getValue().getDelivery().getDispatchId();
        assertThat(dispatchId).isNotEqualTo(OLD_DISPATCH_ID).isNotBlank();
        RerunPublication publication = publicationCaptor.getValue();
        assertThat(publication.getId()).isEqualTo(delivery.getId());
        assertThat(publication.getFrom()).isEqualTo(DeliveryStatus.UNACKED);
        assertThat(publication.getDispatchedAt()).isEqualTo(dispatchedAt);
        assertThat(publication.getDispatchId()).isEqualTo(dispatchId);
        assertThat(publication.getDueAt()).isAfter(publication.getPublishedAt());
        verify(repository, never()).markRepublished(any(), any(), any(), any(Integer.class), any());
        verify(metrics).recordRerunPublished(DeliveryType.TOOL_INSTALLATION);
        verify(metrics, never()).recordRetried(any());
    }

    @Test
    void retryPending_rerunRowMovedOnBeforeTheStore_nothingPublished() {
        // setup
        delivery.setReruns(1);
        delivery.setPayloadJson(RERUN_PAYLOAD_JSON);
        stubDue(delivery);
        stubMachineOnline();
        doReturn(spec).when(registry).require(DeliveryType.TOOL_INSTALLATION);
        when(spec.getPayloadClass()).thenReturn(TestPayload.class);
        when(repository.markRerunPublished(any(RerunPublication.class))).thenReturn(false);

        // execution
        service.retryPending();

        // verifications
        verifyNoInteractions(publisher);
        verify(metrics, never()).recordRerunPublished(any());
    }

    @Test
    void retryPending_rerunPublishFails_storedDispatchKeptForTheNextPass() {
        // setup
        delivery.setReruns(1);
        delivery.setPayloadJson(RERUN_PAYLOAD_JSON);
        stubDue(delivery);
        stubMachineOnline();
        stubSpec();
        when(repository.markRerunPublished(any(RerunPublication.class))).thenReturn(true);
        doThrow(new RuntimeException("nats down")).when(publisher).publish(eq(SUBJECT), any(TestPayload.class));

        // execution
        service.retryPending();

        // verifications
        verify(metrics).recordPublishFailed(DeliveryType.TOOL_INSTALLATION);
        verify(metrics, never()).recordRerunPublished(any());
        verify(repository, never()).postpone(any(), any(), any(Instant.class), any());
        verifyNoInteractions(closer);
    }

    @Test
    void retryPending_typeWithFastSweep_leftToTheFastPass() {
        // setup
        PolicyOverride fast = new PolicyOverride();
        fast.setFastSweep(true);
        properties.setTypes(Map.of(DeliveryType.TOOL_INSTALLATION, fast));
        properties.setEnabled(Map.of(DeliveryType.TOOL_INSTALLATION, true));
        stubWaiting(MACHINE_ID);
        when(machineOnlineStatus.online(Set.of(MACHINE_ID))).thenReturn(Set.of(MACHINE_ID));

        // execution
        service.retryPending();

        // verifications
        verify(repository).findDueOfMachines(eq(DeliveryStatus.PENDING), eq(Set.of(DeliveryType.TOOL_INSTALLATION)), eq(Set.of(MACHINE_ID)), any(Instant.class), eq(BATCH_SIZE));
    }

    @Test
    void retryPendingFast_noTypeWithFastSweep_nothingQueried() {
        // execution
        service.retryPendingFast();

        // verifications
        verifyNoInteractions(repository, machineOnlineStatus, publisher);
    }

    @Test
    void retryPending_nothingDue_machinesNotLookedUp() {
        // setup
        stubWaiting();

        // execution
        service.retryPending();

        // verifications
        verifyNoInteractions(machineOnlineStatus, registry, closer, metrics);
    }

    private MachineDelivery row(String machineId, String payloadJson) {
        return MachineDelivery.builder()
                .id(DeliveryId.of(DeliveryType.TOOL_INSTALLATION, TARGET_ID, machineId))
                .type(DeliveryType.TOOL_INSTALLATION)
                .targetId(TARGET_ID)
                .machineId(machineId)
                .status(DeliveryStatus.PENDING)
                .attempts(NO_ATTEMPTS)
                .errors(0)
                .payloadJson(payloadJson)
                .dispatchedAt(dispatchedAt)
                .dueAt(dispatchedAt.plusSeconds(ACK_THRESHOLD))
                .build();
    }

    private void stubWaiting(String... machineIds) {
        stubWaiting(Set.of(machineIds));
    }

    private void stubWaiting(Set<String> machineIds) {
        when(repository.findDueMachineIds(eq(DeliveryStatus.PENDING), any(Instant.class))).thenReturn(machineIds);
    }

    private void stubDue(MachineDelivery... rows) {
        Set<String> machineIds = Arrays.stream(rows).map(MachineDelivery::getMachineId).collect(toSet());
        stubWaiting(machineIds);
        when(repository.findDueOfMachines(eq(DeliveryStatus.PENDING), anySet(), eq(machineIds), any(Instant.class), eq(BATCH_SIZE))).thenReturn(List.of(rows));
    }

    private void stubOfflineDue(DeviceStatus status, MachineDelivery... rows) {
        stubWaiting(MACHINE_ID);
        when(machineOnlineStatus.online(Set.of(MACHINE_ID))).thenReturn(Set.of());
        when(repository.findDueOfMachines(eq(DeliveryStatus.PENDING), anySet(), eq(List.of(MACHINE_ID)), any(Instant.class))).thenReturn(List.of(rows));
        when(machineOnlineStatus.statuses(Set.of(MACHINE_ID))).thenReturn(Map.of(MACHINE_ID, status));
        lenient().doReturn(spec).when(registry).require(DeliveryType.TOOL_INSTALLATION);
        lenient().when(spec.getDeliverableStatuses()).thenReturn(EnumSet.of(DeviceStatus.ONLINE, DeviceStatus.OFFLINE, DeviceStatus.PENDING));
    }

    private void stubFastDue(MachineDelivery... rows) {
        PolicyOverride fast = new PolicyOverride();
        fast.setFastSweep(true);
        properties.setTypes(Map.of(DeliveryType.TOOL_INSTALLATION, fast));
        properties.setEnabled(Map.of(DeliveryType.TOOL_INSTALLATION, true));
        when(repository.findDue(eq(DeliveryStatus.PENDING), eq(Set.of(DeliveryType.TOOL_INSTALLATION)), any(Instant.class), eq(BATCH_SIZE))).thenReturn(List.of(rows));
    }

    private void stubMachineOnline() {
        stubMachine(DeviceStatus.ONLINE, true);
    }

    private void stubMachineNotOnline() {
        stubMachine(DeviceStatus.OFFLINE, false);
    }

    private void stubMachine(DeviceStatus status, boolean online) {
        when(machineOnlineStatus.statuses(Set.of(MACHINE_ID))).thenReturn(Map.of(MACHINE_ID, status));
        when(machineOnlineStatus.online(Set.of(MACHINE_ID))).thenReturn(online ? Set.of(MACHINE_ID) : Set.of());
        lenient().doReturn(spec).when(registry).require(DeliveryType.TOOL_INSTALLATION);
        lenient().when(spec.getDeliverableStatuses()).thenReturn(EnumSet.of(DeviceStatus.ONLINE, DeviceStatus.OFFLINE, DeviceStatus.PENDING));
    }

    private void stubSpec() {
        doReturn(spec).when(registry).require(DeliveryType.TOOL_INSTALLATION);
        when(spec.getPayloadClass()).thenReturn(TestPayload.class);
        when(spec.subject(MACHINE_ID)).thenReturn(SUBJECT);
    }
    @Test
    void closeOffline_rowThatSkipsByItsOwnRule_cancelledWhateverTheType() {
        // setup
        delivery.setOfflineBehavior(DeliveryOfflineBehavior.SKIP);
        stubOfflineDue(DeviceStatus.OFFLINE, delivery);

        // execution
        service.closeOffline();

        // verifications
        verify(closer).cancel(eq(delivery), eq(DeliveryStatus.UNACKED), any(String.class), any(Instant.class));
    }

    @Test
    void closeOffline_rowThatWaitsByItsOwnRule_leftThoughTheTypeSkips() {
        // setup
        properties.getDefaults().setOfflineBehavior(DeliveryOfflineBehavior.SKIP);
        delivery.setOfflineBehavior(DeliveryOfflineBehavior.RETRY_ON_RECONNECT);
        delivery.setReconnectWindowSeconds(TWO_DAYS_SECONDS);
        stubOfflineDue(DeviceStatus.OFFLINE, delivery);

        // execution
        service.closeOffline();

        // verifications
        verify(repository, never()).postpone(eq(delivery.getId()), eq(DeliveryStatus.UNACKED), eq(dispatchedAt), any(Instant.class));
        verifyNoInteractions(closer);
    }

    @Test
    void closeOffline_rowPastItsOwnWindow_failedThoughTheTypeWouldStillWait() {
        // setup
        properties.getDefaults().setReconnectWindowSeconds(THIRTY_DAYS_SECONDS);
        Instant twoDaysAgo = Instant.now().minusSeconds(TWO_DAYS_SECONDS);
        delivery.setDispatchedAt(twoDaysAgo);
        delivery.setOfflineBehavior(DeliveryOfflineBehavior.RETRY_ON_RECONNECT);
        delivery.setReconnectWindowSeconds(ONE_HOUR_SECONDS);
        stubOfflineDue(DeviceStatus.OFFLINE, delivery);

        // execution
        service.closeOffline();

        // verifications
        verify(closer).fail(eq(delivery), eq(DeliveryFailure.OFFLINE), eq(DeliveryStatus.UNACKED), any(Instant.class));
    }
}
