package com.openframe.client.listener.packageupdate;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.software.PackageUpdateDeviceState;
import com.openframe.data.document.rmm.software.PackageUpdateMode;
import com.openframe.data.document.rmm.software.PackageUpdateRequest;
import com.openframe.data.document.rmm.software.PackageUpdateSource;
import com.openframe.data.document.rmm.software.SoftwareActionStatus;
import com.openframe.data.nats.delivery.PackageUpdateDeliverySeed;
import com.openframe.data.nats.packageupdate.PackageUpdateStatusMessage;
import com.openframe.data.nats.packageupdate.UpdateSource;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.PackageUpdateDeviceStateRepository;
import com.openframe.data.repository.rmm.PackageUpdateRequestRepository;
import com.openframe.delivery.dispatch.DeliveryDispatcher;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.track.DeliveryTracker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PackageUpdateStatusProcessorTest {

    @Mock private MachineRepository machineRepository;
    @Mock private PackageUpdateDeviceStateRepository deviceStateRepository;
    @Mock private PackageUpdateRequestRepository requestRepository;
    @Mock private PackageUpdateExecutionRecorder executionRecorder;
    @Mock private DeliveryDispatcher deliveryDispatcher;
    @Mock private DeliveryTracker deliveryTracker;
    @Mock private PackageAutoUpdateRetry autoUpdateRetry;
    @Mock private AgentAudit agentAudit;

    @Captor private ArgumentCaptor<PackageUpdateDeliverySeed> seedCaptor;

    @InjectMocks private PackageUpdateStatusProcessor processor;

    private static final Instant T = Instant.parse("2026-10-20T14:00:00Z");

    private void verifyNoDeliveryRowTouched() {
        verify(deliveryTracker, never()).done(any(DeliveryRef.class), any());
        verify(deliveryTracker, never()).cancel(any(), any(), any(), any());
    }

    private void machineResolves() {
        Machine m = new Machine();
        m.setMachineId("m1");
        m.setTenantId("t1");
        when(machineRepository.findByMachineId("m1")).thenReturn(Optional.of(m));
    }

    private PackageUpdateDeviceState state(SoftwareActionStatus status) {
        return PackageUpdateDeviceState.builder()
                .tenantId("t1").requestId("req-1").machineId("m1").status(status).build();
    }

    private PackageUpdateRequest request(PackageUpdateSource source, PackageUpdateMode mode, Long deadlineSeconds) {
        return PackageUpdateRequest.builder()
                .tenantId("t1").requestId("req-1").source(source).mode(mode).deadlineSeconds(deadlineSeconds)
                .status(SoftwareActionStatus.SCHEDULED).build();
    }

    private PackageUpdateStatusMessage waiting(String eventId, Instant at,
                                              PackageUpdateStatusMessage.Waiting.Reason reason,
                                              PackageUpdateStatusMessage.Waiting.Phase phase) {
        PackageUpdateStatusMessage e = base(eventId, at, PackageUpdateStatusMessage.State.WAITING);
        PackageUpdateStatusMessage.Waiting w = new PackageUpdateStatusMessage.Waiting();
        w.setReason(reason);
        w.setPhase(phase);
        PackageUpdateStatusMessage.Holder h = new PackageUpdateStatusMessage.Holder();
        h.setApp("chrome.exe");
        h.setUser("jane");
        w.setHolders(List.of(h));
        e.setWaiting(w);
        return e;
    }

    private PackageUpdateStatusMessage failed(String eventId, PackageUpdateStatusMessage.Failed.Reason reason) {
        PackageUpdateStatusMessage e = base(eventId, T, PackageUpdateStatusMessage.State.FAILED);
        PackageUpdateStatusMessage.Failed f = new PackageUpdateStatusMessage.Failed();
        f.setReason(reason);
        f.setMessage("boom");
        f.setExitCode(1L);
        e.setFailed(f);
        return e;
    }

    private PackageUpdateStatusMessage base(String eventId, Instant at, PackageUpdateStatusMessage.State state) {
        PackageUpdateStatusMessage e = new PackageUpdateStatusMessage();
        e.setEventId(eventId);
        e.setRequestId("req-1");
        e.setMachineId("m1");
        e.setAt(at);
        e.setState(state);
        return e;
    }

    @Test
    void unknownMachine_isIgnored() {
        when(machineRepository.findByMachineId("m1")).thenReturn(Optional.empty());

        processor.process("m1", base("e1", T, PackageUpdateStatusMessage.State.DONE));

        verifyNoInteractions(deviceStateRepository, requestRepository);
    }

    @Test
    void waiting_setsWaitingStatusDetailAndRollsUp() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.SCHEDULED);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));
        when(deviceStateRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(List.of(st));

        processor.process("m1", waiting("e1", T,
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.PROMPT));

        verify(deviceStateRepository).save(st);
        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.WAITING);
        assertThat(st.getWaitingReason()).isEqualTo("APP_RUNNING");
        assertThat(st.getWaitingPhase()).isEqualTo("PROMPT");
        assertThat(st.getHolders()).singleElement().satisfies(h -> {
            assertThat(h.getApp()).isEqualTo("chrome.exe");
            assertThat(h.getUser()).isEqualTo("jane");
        });
        assertThat(st.getLastEventId()).isEqualTo("e1");
        assertThat(st.getLastEventAt()).isEqualTo(T);
        assertThat(st.getDeadlineAt()).isNull();                 // admin Update now: no deadline

        verify(requestRepository).save(any());                   // rolled up to WAITING
        verify(executionRecorder).record(any(), eq("m1"), any()); // mirrored onto the history row
        verifyNoInteractions(deliveryDispatcher);
        verifyNoDeliveryRowTouched(); // no deadline, no force
    }

    @Test
    void historyRowWriteFails_stateIsNotSaved_soTheRedeliveryIsNotTakenForADuplicate() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.SCHEDULED);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));
        doThrow(new IllegalStateException("mongo down")).when(executionRecorder).record(any(), any(), any());

        assertThatThrownBy(() -> processor.process("m1", base("e1", T, PackageUpdateStatusMessage.State.DONE)))
                .isInstanceOf(IllegalStateException.class);

        verify(deviceStateRepository, never()).save(any());
    }

    @Test
    void duplicateEvent_isSkipped() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setLastEventId("e1");
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));

        processor.process("m1", base("e1", T.plusSeconds(10), PackageUpdateStatusMessage.State.DONE));

        verify(deviceStateRepository, never()).save(any());
        verify(requestRepository, never()).save(any());
        verifyNoInteractions(executionRecorder);
    }

    @Test
    void duplicateEvent_afterAFailedRollUp_rollsUpAgain() {
        // the state was saved, the roll-up then failed and the event came back: the request must still roll up
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.COMPLETED);
        st.setLastEventId("e1");
        PackageUpdateRequest req = request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null);   // still SCHEDULED
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(req));
        when(deviceStateRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(List.of(st));

        processor.process("m1", base("e1", T, PackageUpdateStatusMessage.State.DONE));

        verify(requestRepository).save(req);
        assertThat(req.getStatus()).isEqualTo(SoftwareActionStatus.COMPLETED);
        verify(deviceStateRepository, never()).save(any());
        verifyNoInteractions(executionRecorder);
    }

    @Test
    void staleEvent_isSkipped() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.COMPLETED);
        st.setLastEventId("e2");
        st.setLastEventAt(T.plusSeconds(60));
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));

        processor.process("m1", base("e1", T, PackageUpdateStatusMessage.State.WAITING));  // older than lastEventAt

        verify(deviceStateRepository, never()).save(any());
    }

    @Test
    void waitingAfterTheUpdateCompleted_isIgnored_theActionStaysCompleted() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.COMPLETED);
        st.setLastEventId("e2");
        st.setLastEventAt(T);
        st.setDoneResult("UPGRADED");
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));

        PackageUpdateStatusMessage late = waiting("e3", T.plusSeconds(60),
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING, PackageUpdateStatusMessage.Waiting.Phase.PROMPT);
        processor.process("m1", late);

        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.COMPLETED);
        assertThat(st.getDoneResult()).isEqualTo("UPGRADED");
        assertThat(st.getWaitingReason()).isNull();
        verify(deviceStateRepository, never()).save(any());
        verifyNoInteractions(executionRecorder, deliveryDispatcher, deliveryTracker, requestRepository);
    }

    @Test
    void waitingAfterTheUpdateFailed_stillApplies() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.FAILED);
        st.setLastEventId("e2");
        st.setLastEventAt(T);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.FORCE, null)));
        when(deviceStateRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(List.of(st));

        PackageUpdateStatusMessage again = waiting("e3", T.plusSeconds(60),
                PackageUpdateStatusMessage.Waiting.Reason.MANAGER_BUSY, PackageUpdateStatusMessage.Waiting.Phase.PROMPT);
        processor.process("m1", again);

        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.WAITING);
        verify(deviceStateRepository).save(st);
    }

    @Test
    void done_completesAndClearsWaitingDetail() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setWaitingReason("APP_RUNNING");
        st.setHolders(List.of(PackageUpdateDeviceState.Holder.builder().app("chrome.exe").user("jane").build()));
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));
        when(deviceStateRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(List.of(st));

        PackageUpdateStatusMessage e = base("e3", T.plusSeconds(120), PackageUpdateStatusMessage.State.DONE);
        PackageUpdateStatusMessage.Done d = new PackageUpdateStatusMessage.Done();
        d.setResult(PackageUpdateStatusMessage.Done.Result.UPGRADED);
        d.setRebootRequired(true);
        e.setDone(d);

        processor.process("m1", e);

        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.COMPLETED);
        assertThat(st.getDoneResult()).isEqualTo("UPGRADED");
        assertThat(st.getRebootRequired()).isTrue();
        assertThat(st.getWaitingReason()).isNull();              // stale waiting detail cleared
        assertThat(st.getHolders()).isNull();
        verifyNoInteractions(deliveryDispatcher);
        // no deadline, no prompt held: nothing to withdraw
        verify(deliveryTracker, never()).cancel(any(), any(), any(), any());
    }

    @Test
    void firstAppRunningWaiting_armsDeadline_andSchedulesTheForceForItBeforeTheStateIsSaved() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.SCHEDULED);
        PackageUpdateRequest req = request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, 3600L);
        req.setForceCountdownSeconds(300);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(req));
        when(deviceStateRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(List.of(st));

        processor.process("m1", waiting("e1", T,
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.PROMPT));

        assertThat(st.getDeadlineAt()).isEqualTo(T.plusSeconds(3600));
        InOrder order = inOrder(deliveryDispatcher, deviceStateRepository);
        order.verify(deliveryDispatcher).schedule(seedCaptor.capture(), eq(T.plusSeconds(3600)));
        order.verify(deviceStateRepository).save(st);
        PackageUpdateDeliverySeed seed = seedCaptor.getValue();
        assertThat(seed.getMode()).isEqualTo(PackageUpdateMode.FORCE);
        assertThat(seed.getCountdownSeconds()).isEqualTo(300);
        assertThat(seed.getMachineId()).isEqualTo("m1");
        assertThat(seed.getRequestId()).isEqualTo("req-1");              // the agent finds the request by it
        assertThat(seed.getTargetId()).isEqualTo("req-1:deadline");      // a row of its own, the WAIT keeps its row
        verifyNoDeliveryRowTouched();
    }

    @Test
    void waitingAgain_deadlineArmedEarlier_forceNotScheduledTwice() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setDeadlineAt(T.plusSeconds(3600));
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, 3600L)));

        processor.process("m1", waiting("e2", T.plusSeconds(60),
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.PROMPT));

        assertThat(st.getDeadlineAt()).isEqualTo(T.plusSeconds(3600));
        verifyNoInteractions(deliveryDispatcher);
        verifyNoDeliveryRowTouched();
    }

    @Test
    void postponedByTheUser_nextPromptIsTheIntervalLater_theDeadlineArmedEarlierStays() {
        ReflectionTestUtils.setField(processor, "askAgainSeconds", 1800L);
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setDeadlineAt(T.plusSeconds(3600));
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, 3600L)));

        processor.process("m1", waiting("e2", T.plusSeconds(60),
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.POSTPONED));

        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.WAITING);
        assertThat(st.getWaitingPhase()).isEqualTo("POSTPONED");
        assertThat(st.getAskAgainAt()).isEqualTo(T.plusSeconds(1860));
        assertThat(st.getDeadlineAt()).isEqualTo(T.plusSeconds(3600));
        // the force after the prompt: the agent drops an order older than the one it holds
        InOrder order = inOrder(deliveryDispatcher, deviceStateRepository);
        order.verify(deliveryDispatcher).schedule(seedCaptor.capture(), eq(T.plusSeconds(1860)));
        order.verify(deliveryDispatcher).schedule(seedCaptor.capture(), eq(T.plusSeconds(3600)));
        order.verify(deviceStateRepository).save(st);
        PackageUpdateDeliverySeed prompt = seedCaptor.getAllValues().get(0);
        assertThat(prompt.getMode()).isEqualTo(PackageUpdateMode.WAIT);
        assertThat(prompt.getTargetId()).isEqualTo("req-1");
        PackageUpdateDeliverySeed force = seedCaptor.getAllValues().get(1);
        assertThat(force.getMode()).isEqualTo(PackageUpdateMode.FORCE);
        assertThat(force.getTargetId()).isEqualTo("req-1:deadline");
        verifyNoDeliveryRowTouched();
    }

    @Test
    void postponedByTheUser_theDeadlineComesFirst_noNextPrompt() {
        ReflectionTestUtils.setField(processor, "askAgainSeconds", 86400L);
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setDeadlineAt(T.plusSeconds(3600));
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, 3600L)));

        processor.process("m1", waiting("e2", T.plusSeconds(60),
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.POSTPONED));

        assertThat(st.getWaitingPhase()).isEqualTo("POSTPONED");
        assertThat(st.getAskAgainAt()).isNull();
        verifyNoInteractions(deliveryDispatcher);
        verifyNoDeliveryRowTouched();
    }

    @Test
    void postponedByTheUser_noDeadline_nextPromptIsTheIntervalLater() {
        ReflectionTestUtils.setField(processor, "askAgainSeconds", 86400L);
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));

        processor.process("m1", waiting("e2", T,
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.POSTPONED));

        assertThat(st.getAskAgainAt()).isEqualTo(T.plusSeconds(86400));
        verify(deliveryDispatcher).schedule(seedCaptor.capture(), eq(T.plusSeconds(86400)));
        PackageUpdateDeliverySeed prompt = seedCaptor.getValue();
        assertThat(prompt.getMode()).isEqualTo(PackageUpdateMode.WAIT);
        assertThat(prompt.getRequestId()).isEqualTo("req-1");
        assertThat(prompt.getTargetId()).isEqualTo("req-1");
        verifyNoMoreInteractions(deliveryDispatcher);
    }

    // the agent takes a newer sequence of a finished request as a new order and would run the update again
    @Test
    void finishedWhileTheNextPromptIsHeld_thePromptIsWithdrawn() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        MachineDelivery held = MachineDelivery.builder().status(DeliveryStatus.PENDING).build();
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));
        when(deliveryTracker.find(DeliveryType.PACKAGE_UPDATE, "req-1", "m1")).thenReturn(Optional.of(held));

        processor.process("m1", base("e3", T, PackageUpdateStatusMessage.State.DONE));

        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.COMPLETED);
        InOrder order = inOrder(deliveryTracker, autoUpdateRetry);
        order.verify(deliveryTracker).cancel(eq(DeliveryType.PACKAGE_UPDATE), eq("req-1"), eq("m1"), any());
        order.verify(autoUpdateRetry).scheduleIfDue(eq(st), any());      // a retry takes the row after the withdrawal
        verifyNoInteractions(deliveryDispatcher);
    }

    // the agent's own result comes only after the update: a row left open would time out while the user decides
    @Test
    void waiting_theOrderIsOnTheDevice_itsRowIsClosedByTheStatus() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.SCHEDULED);
        MachineDelivery onTheDevice = MachineDelivery.builder().status(DeliveryStatus.ACKED).dispatchId("d1").build();
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));
        when(deliveryTracker.find(DeliveryType.PACKAGE_UPDATE, "req-1", "m1")).thenReturn(Optional.of(onTheDevice));

        processor.process("m1", waiting("e1", T,
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.PROMPT));

        verify(deliveryTracker).done(new DeliveryRef(DeliveryType.PACKAGE_UPDATE, "req-1", "d1"), "m1");
        verify(deliveryTracker, never()).cancel(any(), any(), any(), any());
    }

    @Test
    void finished_theOrderIsOnTheDevice_itsRowIsClosedByTheStatus() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        MachineDelivery onTheDevice = MachineDelivery.builder().status(DeliveryStatus.ACKED).dispatchId("d1").build();
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));
        when(deliveryTracker.find(DeliveryType.PACKAGE_UPDATE, "req-1", "m1")).thenReturn(Optional.of(onTheDevice));

        processor.process("m1", base("e3", T, PackageUpdateStatusMessage.State.DONE));

        verify(deliveryTracker).done(new DeliveryRef(DeliveryType.PACKAGE_UPDATE, "req-1", "d1"), "m1");
        verify(deliveryTracker, never()).cancel(any(), any(), any(), any());
    }

    // PENDING is the next prompt held for its moment, FAILED a row the engine already closed
    @ParameterizedTest
    @EnumSource(value = DeliveryStatus.class, names = "ACKED", mode = EnumSource.Mode.EXCLUDE)
    void waiting_theRowIsNotWaitingForAResult_itIsLeftAsItIs(DeliveryStatus status) {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.SCHEDULED);
        MachineDelivery row = MachineDelivery.builder().status(status).dispatchId("d1").build();
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));
        when(deliveryTracker.find(DeliveryType.PACKAGE_UPDATE, "req-1", "m1")).thenReturn(Optional.of(row));

        processor.process("m1", waiting("e1", T,
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.PROMPT));

        verifyNoDeliveryRowTouched();
    }

    @Test
    void promptShownAgainAfterPostponed_clearsTheNextPromptTime() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setWaitingPhase("POSTPONED");
        st.setAskAgainAt(T.plusSeconds(1800));
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));

        processor.process("m1", waiting("e3", T.plusSeconds(1800),
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.PROMPT));

        assertThat(st.getWaitingPhase()).isEqualTo("PROMPT");
        assertThat(st.getAskAgainAt()).isNull();
    }

    @Test
    void doneBeforeTheDeadline_withdrawsTheScheduledForce() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setDeadlineAt(Instant.now().plusSeconds(3600));
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, 3600L)));

        processor.process("m1", base("e2", T, PackageUpdateStatusMessage.State.DONE));

        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.COMPLETED);
        verify(deliveryTracker).cancel(eq(DeliveryType.PACKAGE_UPDATE), eq("req-1:deadline"), eq("m1"), any());
        verify(deliveryTracker, never()).cancel(eq(DeliveryType.PACKAGE_UPDATE), eq("req-1"), eq("m1"), any());
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void updateNowByTheUser_deadlineArmedEarlier_theForceGoesOutAtOnceOnTheDeadlineRow_noCountdown() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setDeadlineAt(Instant.now().plusSeconds(3600));
        PackageUpdateRequest req = request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, 3600L);
        req.setForceCountdownSeconds(300);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(req));

        processor.process("m1", waiting("e2", T,
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.APPROVED));

        assertThat(st.getDeadlineAt()).isBeforeOrEqualTo(Instant.now());
        assertThat(st.getWaitingPhase()).isEqualTo("APPROVED");
        InOrder order = inOrder(deliveryDispatcher, deviceStateRepository);
        order.verify(deliveryDispatcher).schedule(seedCaptor.capture(), eq(st.getDeadlineAt()));
        order.verify(deviceStateRepository).save(st);
        PackageUpdateDeliverySeed seed = seedCaptor.getValue();
        assertThat(seed.getMode()).isEqualTo(PackageUpdateMode.FORCE);
        assertThat(seed.getCountdownSeconds()).isZero();
        assertThat(seed.getRequestId()).isEqualTo("req-1");
        assertThat(seed.getTargetId()).isEqualTo("req-1:deadline");      // replaces the force held for the deadline
        verifyNoDeliveryRowTouched();
    }

    @Test
    void updateNowByTheUser_requestWithoutADeadline_theForceGoesOutAtOnce() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));

        processor.process("m1", waiting("e2", T,
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.APPROVED));

        verify(deliveryDispatcher).schedule(seedCaptor.capture(), eq(st.getDeadlineAt()));
        assertThat(st.getDeadlineAt()).isBeforeOrEqualTo(Instant.now());
        assertThat(seedCaptor.getValue().getMode()).isEqualTo(PackageUpdateMode.FORCE);
    }

    // the countdown of a FORCE request shows Update Now too
    @Test
    void updateNowByTheUser_requestAlreadyForced_theForceGoesOutAgainWithNoCountdown() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        PackageUpdateRequest req = request(PackageUpdateSource.ADMIN, PackageUpdateMode.FORCE, null);
        req.setForceCountdownSeconds(300);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(req));

        processor.process("m1", waiting("e2", T,
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.APPROVED));

        assertThat(st.getDeadlineAt()).isBeforeOrEqualTo(Instant.now());
        verify(deliveryDispatcher).schedule(seedCaptor.capture(), eq(st.getDeadlineAt()));
        PackageUpdateDeliverySeed seed = seedCaptor.getValue();
        assertThat(seed.getMode()).isEqualTo(PackageUpdateMode.FORCE);
        assertThat(seed.getCountdownSeconds()).isZero();
        assertThat(seed.getSource().getOrigin()).isEqualTo(UpdateSource.Origin.USER);
        assertThat(seed.getRequestId()).isEqualTo("req-1");
        verifyNoDeliveryRowTouched();
    }

    // the force's row takes the agent's result; the WAIT row would wait for one until its timeout
    @Test
    void finishedPastTheDeadline_theForceDidIt_theWaitRowIsWithdrawn() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setDeadlineAt(Instant.now().minusSeconds(60));
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, 3600L)));

        processor.process("m1", failed("e2", PackageUpdateStatusMessage.Failed.Reason.TIMEOUT));

        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.FAILED);
        verify(deliveryTracker).cancel(eq(DeliveryType.PACKAGE_UPDATE), eq("req-1"), eq("m1"), any());
        verify(deliveryTracker, never()).cancel(eq(DeliveryType.PACKAGE_UPDATE), eq("req-1:deadline"), eq("m1"), any());
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void stillWaitingPastTheDeadline_nothingIsWithdrawn() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setDeadlineAt(Instant.now().minusSeconds(60));
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, 3600L)));

        processor.process("m1", waiting("e2", T,
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.COUNTDOWN));

        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.WAITING);
        verifyNoInteractions(deliveryDispatcher);
        verifyNoDeliveryRowTouched();
    }

    @Test
    void schedulingTheForceFails_stateIsNotSaved_soTheRedeliveryArmsTheDeadlineAgain() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.SCHEDULED);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, 3600L)));
        doThrow(new IllegalStateException("mongo down")).when(deliveryDispatcher).schedule(any(), any());

        assertThatThrownBy(() -> processor.process("m1", waiting("e1", T,
                PackageUpdateStatusMessage.Waiting.Reason.APP_RUNNING,
                PackageUpdateStatusMessage.Waiting.Phase.PROMPT)))
                .isInstanceOf(IllegalStateException.class);

        verify(deviceStateRepository, never()).save(any());
    }

    @Test
    void failedStatus_retryDecidedBeforeTheStateIsSaved() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        PackageUpdateRequest req = request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, null);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(req));

        processor.process("m1", failed("e2", PackageUpdateStatusMessage.Failed.Reason.TIMEOUT));

        InOrder order = inOrder(autoUpdateRetry, deviceStateRepository);
        order.verify(autoUpdateRetry).scheduleIfDue(st, req);
        order.verify(deviceStateRepository).save(st);
    }

    @Test
    void failedStatus_policyDecidedBeforeTheStateIsSaved() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        PackageUpdateRequest req = request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, null);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(req));

        processor.process("m1", failed("e2", PackageUpdateStatusMessage.Failed.Reason.NOT_INSTALLED));

        InOrder order = inOrder(autoUpdateRetry, deviceStateRepository);
        order.verify(autoUpdateRetry).turnOffIfPackageRemoved(st, req);
        order.verify(deviceStateRepository).save(st);
    }

    @Test
    void schedulingTheRetryFails_stateIsNotSaved_soTheRedeliveryDecidesAgain() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        PackageUpdateRequest req = request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, null);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(req));
        doThrow(new IllegalStateException("mongo down")).when(autoUpdateRetry).scheduleIfDue(st, req);

        assertThatThrownBy(() -> processor.process("m1", failed("e2", PackageUpdateStatusMessage.Failed.Reason.TIMEOUT)))
                .isInstanceOf(IllegalStateException.class);

        verify(deviceStateRepository, never()).save(any());
    }

    @Test
    void undelivered_retryDecidedBeforeTheStateIsSaved() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.SCHEDULED);
        PackageUpdateRequest req = request(PackageUpdateSource.AUTO, PackageUpdateMode.WAIT, null);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(req));

        processor.failUndelivered("m1", "req-1", DeliveryFailure.EXHAUSTED);

        InOrder order = inOrder(autoUpdateRetry, deviceStateRepository);
        order.verify(autoUpdateRetry).scheduleIfDue(st, req);
        order.verify(deviceStateRepository).save(st);
    }

    @Test
    void undelivered_deviceAlreadyReported_noRetry() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.FAILED);
        st.setLastEventId("e1");
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));

        processor.failUndelivered("m1", "req-1", DeliveryFailure.EXHAUSTED);

        verifyNoInteractions(autoUpdateRetry);
    }

    @Test
    void undelivered_movesUpdatedAt() {
        machineResolves();
        Instant before = Instant.parse("2026-10-30T10:00:00Z");
        PackageUpdateDeviceState state = PackageUpdateDeviceState.builder()
                .tenantId("t1").requestId("req-1").machineId("m1").status(SoftwareActionStatus.SCHEDULED).updatedAt(before)
                .build();
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(state));

        processor.failUndelivered("m1", "req-1", DeliveryFailure.EXHAUSTED);

        assertThat(state.getUpdatedAt()).isAfter(before);
    }

    @Test
    void undelivered_deviceNeverReported_failsItRecordsHistoryAndClosesTheRequest() {
        machineResolves();
        PackageUpdateRequest req = request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null);
        req.setStatus(SoftwareActionStatus.IN_PROGRESS);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.empty());
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(req));
        ArgumentCaptor<PackageUpdateDeviceState> saved = ArgumentCaptor.forClass(PackageUpdateDeviceState.class);
        when(deviceStateRepository.save(saved.capture())).thenAnswer(inv -> inv.getArgument(0));
        when(deviceStateRepository.findByTenantIdAndRequestId("t1", "req-1")).thenAnswer(inv -> List.of(saved.getValue()));

        processor.failUndelivered("m1", "req-1", DeliveryFailure.EXHAUSTED);

        PackageUpdateDeviceState st = saved.getValue();
        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.FAILED);
        assertThat(st.getState()).isEqualTo("FAILED");
        assertThat(st.getFailedReason()).isEqualTo("NOT_DELIVERED");
        assertThat(st.getFailedMessage()).isEqualTo("EXHAUSTED");
        assertThat(st.getLastEventId()).isNull();
        assertThat(st.getLastEventAt()).isNull();
        verify(executionRecorder).recordUndelivered(req, "m1", DeliveryFailure.EXHAUSTED);
        verify(requestRepository).save(req);
        assertThat(req.getStatus()).isEqualTo(SoftwareActionStatus.FAILED);
    }

    @Test
    void undelivered_deviceAlreadyReported_receiptLostOnly_leftAlone() {
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.WAITING);
        st.setLastEventId("e1");
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));

        processor.failUndelivered("m1", "req-1", DeliveryFailure.TIMEOUT);

        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.WAITING);
        verify(deviceStateRepository, never()).save(any());
        verifyNoInteractions(requestRepository, executionRecorder);
    }

    @Test
    void undelivered_unknownMachine_isIgnored() {
        when(machineRepository.findByMachineId("m1")).thenReturn(Optional.empty());

        processor.failUndelivered("m1", "req-1", DeliveryFailure.OFFLINE);

        verifyNoInteractions(deviceStateRepository, requestRepository, executionRecorder);
    }

    @Test
    void auditForcedUpdateNotDelivered_neverReachedTheDevice_storedForTheRequestOfTheForcedOrder() {
        // setup
        machineResolves();
        PackageUpdateRequest request = request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, 3600L);
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(request));

        // execution
        processor.auditForcedUpdateNotDelivered("m1", "req-1:deadline", DeliveryFailure.OFFLINE);

        // verifications
        verify(agentAudit).recordForcedUpdateNotDelivered(request, "m1", "req-1:deadline", DeliveryFailure.OFFLINE);
    }

    @ParameterizedTest
    @EnumSource(value = DeliveryFailure.class, names = {"AGENT_ERROR", "TIMEOUT"})
    void auditForcedUpdateNotDelivered_deviceHadTheOrder_nothingStored(DeliveryFailure failure) {
        // execution
        processor.auditForcedUpdateNotDelivered("m1", "req-1:deadline", failure);

        // verifications
        verifyNoInteractions(agentAudit);
    }

    @Test
    void statusArrivingAfterUndelivered_stillApplies() {
        // the agent had the order after all: its first event is not taken for a stale one
        machineResolves();
        PackageUpdateDeviceState st = state(SoftwareActionStatus.FAILED);
        PackageUpdateDeviceStateReducer.applyUndelivered(st, DeliveryFailure.TIMEOUT);
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(st));
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1"))
                .thenReturn(Optional.of(request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null)));

        processor.process("m1", base("e1", T, PackageUpdateStatusMessage.State.DONE));

        assertThat(st.getStatus()).isEqualTo(SoftwareActionStatus.COMPLETED);
        assertThat(st.getFailedReason()).isNull();
        verify(deviceStateRepository).save(st);
    }

    @Test
    void rollUp_mixedDevices() {
        machineResolves();
        PackageUpdateDeviceState m1 = state(SoftwareActionStatus.SCHEDULED);
        PackageUpdateDeviceState m2 = PackageUpdateDeviceState.builder()
                .tenantId("t1").requestId("req-1").machineId("m2").status(SoftwareActionStatus.COMPLETED).build();
        when(deviceStateRepository.findByTenantIdAndRequestIdAndMachineId("t1", "req-1", "m1")).thenReturn(Optional.of(m1));
        PackageUpdateRequest req = request(PackageUpdateSource.ADMIN, PackageUpdateMode.WAIT, null);
        when(requestRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(Optional.of(req));
        when(deviceStateRepository.findByTenantIdAndRequestId("t1", "req-1")).thenReturn(List.of(m1, m2));

        processor.process("m1", failed("e1", PackageUpdateStatusMessage.Failed.Reason.TIMEOUT));  // m1 -> FAILED

        // m1 FAILED + m2 COMPLETED, all terminal, one failed -> request FAILED
        assertThat(req.getStatus()).isEqualTo(SoftwareActionStatus.FAILED);
        verify(requestRepository).save(req);
    }
}
