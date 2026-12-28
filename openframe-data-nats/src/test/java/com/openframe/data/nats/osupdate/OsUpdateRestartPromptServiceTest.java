package com.openframe.data.nats.osupdate;

import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateRestartPrompt;
import com.openframe.data.nats.delivery.OsUpdateRestartDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.delivery.route.NatsAudit;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMode;
import com.openframe.data.nats.rmm.model.OsUpdateRestartStatusMessage;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.dispatch.DeliveryDispatcher;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.delivery.track.DeliveryTracker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.AdditionalAnswers.answerVoid;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateRestartPromptServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String REQUEST_ID = "install-request-1";
    private static final String POLICY_ID = "policy-1";
    private static final long THREE_DAYS = Duration.ofDays(3).toSeconds();
    private static final long TWELVE_HOURS = Duration.ofHours(12).toSeconds();
    private static final int COUNTDOWN_SECONDS = 300;
    private static final Duration RECONNECT_WINDOW = Duration.ofHours(4);
    private static final Instant FIRST_ASKED_AT = Instant.parse("2026-12-10T09:00:00Z");
    private static final Instant POSTPONED_AT = Instant.parse("2026-12-10T09:01:00Z");
    private static final Instant DEADLINE_AT = Instant.parse("2026-12-13T09:00:00Z");
    private static final String DEADLINE_REQUEST_ID =
            UUID.nameUUIDFromBytes("install-request-1deadline".getBytes(StandardCharsets.UTF_8)).toString();
    private static final String RESTART_NOW_REQUEST_ID =
            UUID.nameUUIDFromBytes("install-request-1restart-now".getBytes(StandardCharsets.UTF_8)).toString();

    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private DeliveryRouter deliveryRouter;
    @Mock private DeliveryDispatcher deliveryDispatcher;
    @Mock private DeliveryTracker deliveryTracker;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private NatsAudit natsAudit;
    @Captor private ArgumentCaptor<DeliverySeed> deliverySeedCaptor;
    @Captor private ArgumentCaptor<Instant> heldUntilCaptor;

    @InjectMocks private OsUpdateRestartPromptService service;

    private DeviceOsState deviceOsState;

    @BeforeEach
    void setUp() {
        deviceOsState = DeviceOsState.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .build();
        ReflectionTestUtils.setField(service, "reconnectWindow", RECONNECT_WINDOW);
        auditRunsTheWork();
    }

    @Test
    void applyRestartStatus_deviceWithoutAnOsReport_nothingSavedOrHeld() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.ASKED), FIRST_ASKED_AT);

        // verifications
        verify(deviceOsStateRepository, never()).save(any());
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_firstPromptOfADeviceInAPolicyWithADeadline_promptStartedAndRestartHeldForTheDeadline() {
        // setup
        givenStoredState();
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.ASKED), FIRST_ASKED_AT);

        // verifications
        verify(deviceOsStateRepository).save(deviceOsState);
        OsUpdateRestartPrompt restartPrompt = deviceOsState.getRestartPrompt();
        assertThat(restartPrompt.getRequestId()).isEqualTo(REQUEST_ID);
        assertThat(restartPrompt.getFirstAskedAt()).isEqualTo(FIRST_ASKED_AT);
        assertThat(restartPrompt.getDeadlineAt()).isEqualTo(DEADLINE_AT);
        assertThat(restartPrompt.getRestartDeadlineSeconds()).isEqualTo(THREE_DAYS);
        assertThat(restartPrompt.getRestartCountdownSeconds()).isEqualTo(COUNTDOWN_SECONDS);
        assertThat(restartPrompt.getPostponeCount()).isZero();
        assertThat(restartPrompt.getAskAgainAt()).isNull();
        assertThat(restartPrompt.getLastStatusAt()).isEqualTo(FIRST_ASKED_AT);
        assertThat(restartPrompt.getDeadlineRequestId()).isEqualTo(DEADLINE_REQUEST_ID);
        verify(deliveryDispatcher).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(seed.getRequestId()).isEqualTo(DEADLINE_REQUEST_ID);
        assertThat(seed.getTargetId()).isEqualTo(DEADLINE_REQUEST_ID);
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.FORCE);
        assertThat(seed.getCountdownSeconds()).isEqualTo(COUNTDOWN_SECONDS);
        assertThat(seed.getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.RETRY_ON_RECONNECT);
        assertThat(seed.getReconnectWindowSeconds()).isEqualTo(RECONNECT_WINDOW.toSeconds());
        assertThat(seed.getValidUntil()).isEqualTo(DEADLINE_AT.plus(RECONNECT_WINDOW));
        assertThat(heldUntilCaptor.getValue()).isEqualTo(DEADLINE_AT);
        verify(natsAudit).restartAtDeadline(eq(MACHINE_ID), eq(DEADLINE_REQUEST_ID), eq(DEADLINE_AT), any());
    }

    @Test
    void applyRestartStatus_firstPromptOfADeviceInNoPolicy_promptWithoutADeadlineAndNothingHeld() {
        // setup
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.ASKED), FIRST_ASKED_AT);

        // verifications
        verify(deviceOsStateRepository).save(deviceOsState);
        assertThat(deviceOsState.getRestartPrompt().getDeadlineAt()).isNull();
        verifyNoInteractions(osUpdatePolicyRepository, deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_firstPromptInAPolicyWithoutADeadline_promptWithoutADeadlineAndNothingHeld() {
        // setup
        givenStoredState();
        givenPolicy(null, null);

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.ASKED), FIRST_ASKED_AT);

        // verifications
        assertThat(deviceOsState.getRestartPrompt().getDeadlineAt()).isNull();
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_postponedWithoutADeadline_countedAndTheNextPromptHeldForADay() {
        // setup
        deviceOsState.setRestartPrompt(storedPrompt(null));
        givenStoredState();
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);
        Instant askAgainAt = POSTPONED_AT.plus(Duration.ofDays(1));

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.POSTPONED), POSTPONED_AT);

        // verifications
        OsUpdateRestartPrompt restartPrompt = deviceOsState.getRestartPrompt();
        assertThat(restartPrompt.getPostponeCount()).isEqualTo(1);
        assertThat(restartPrompt.getLastPostponedAt()).isEqualTo(POSTPONED_AT);
        assertThat(restartPrompt.getAskAgainAt()).isEqualTo(askAgainAt);
        assertThat(restartPrompt.getFirstAskedAt()).isEqualTo(FIRST_ASKED_AT);
        verify(deviceOsStateRepository).save(deviceOsState);
        verify(deliveryDispatcher).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.ASK);
        assertThat(seed.getTargetId()).isEqualTo(REQUEST_ID);
        assertThat(seed.getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.RETRY_ON_RECONNECT);
        assertThat(seed.getCountdownSeconds()).isNull();
        assertThat(heldUntilCaptor.getValue()).isEqualTo(askAgainAt);
        verify(natsAudit).askToRestart(any());
        verifyNoInteractions(osUpdatePolicyRepository);
    }

    @Test
    void applyRestartStatus_restartNow_forcedRestartSentAtOnceAndNoPromptHeld() {
        // setup
        OsUpdateRestartPrompt storedPrompt = storedPrompt(DEADLINE_AT);
        storedPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(storedPrompt);
        givenStoredState();
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.RESTART_NOW), POSTPONED_AT);

        // verifications
        InOrder dispatchedBeforeSaved = inOrder(deliveryDispatcher, deviceOsStateRepository);
        dispatchedBeforeSaved.verify(deliveryDispatcher).dispatch(deliverySeedCaptor.capture());
        dispatchedBeforeSaved.verify(deviceOsStateRepository).save(deviceOsState);
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.FORCE);
        assertThat(seed.getTargetId()).isEqualTo(RESTART_NOW_REQUEST_ID);
        assertThat(seed.getCountdownSeconds()).isNull();
        assertThat(seed.getOfflineBehavior()).isEqualTo(DeliveryOfflineBehavior.RETRY_ON_RECONNECT);
        assertThat(seed.getReconnectWindowSeconds()).isEqualTo(RECONNECT_WINDOW.toSeconds());
        assertThat(seed.getValidUntil()).isEqualTo(POSTPONED_AT.plus(RECONNECT_WINDOW));
        OsUpdateRestartPrompt restartPrompt = deviceOsState.getRestartPrompt();
        assertThat(restartPrompt.getAskAgainAt()).isNull();
        assertThat(restartPrompt.getPostponeCount()).isZero();
        assertThat(restartPrompt.getDeadlineRequestId()).isEqualTo(DEADLINE_REQUEST_ID);
        assertThat(restartPrompt.getLastStatusAt()).isEqualTo(POSTPONED_AT);
        verify(natsAudit).restartNow(eq(deviceOsState), eq(RESTART_NOW_REQUEST_ID), any());
        verifyNoMoreInteractions(deliveryDispatcher);
        verifyNoInteractions(deliveryTracker);
    }

    @Test
    void applyRestartStatus_restartNowAndNoRouteReachesTheDevice_promptSavedAndNothingSent() {
        // setup
        deviceOsState.setRestartPrompt(storedPrompt(null));
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.RESTART_NOW), POSTPONED_AT);

        // verifications
        verify(deviceOsStateRepository).save(deviceOsState);
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_postponedWhenTheDeadlineComesBeforeTheNextPrompt_countedAndNothingHeld() {
        // setup
        deviceOsState.setRestartPrompt(storedPrompt(POSTPONED_AT.plusSeconds(TWELVE_HOURS)));
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.POSTPONED), POSTPONED_AT);

        // verifications
        OsUpdateRestartPrompt restartPrompt = deviceOsState.getRestartPrompt();
        assertThat(restartPrompt.getPostponeCount()).isEqualTo(1);
        assertThat(restartPrompt.getAskAgainAt()).isNull();
        verify(deviceOsStateRepository).save(deviceOsState);
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_promptHeldForLaterShown_askAgainClearedAndNothingHeldAgain() {
        // setup
        OsUpdateRestartPrompt storedPrompt = storedPrompt(null);
        storedPrompt.setPostponeCount(1);
        storedPrompt.setAskAgainAt(POSTPONED_AT.plus(Duration.ofDays(1)));
        storedPrompt.setLastStatusAt(POSTPONED_AT);
        deviceOsState.setRestartPrompt(storedPrompt);
        givenStoredState();
        Instant shownAgainAt = POSTPONED_AT.plus(Duration.ofDays(1));

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.ASKED), shownAgainAt);

        // verifications
        OsUpdateRestartPrompt restartPrompt = deviceOsState.getRestartPrompt();
        assertThat(restartPrompt.getAskAgainAt()).isNull();
        assertThat(restartPrompt.getPostponeCount()).isEqualTo(1);
        assertThat(restartPrompt.getFirstAskedAt()).isEqualTo(FIRST_ASKED_AT);
        assertThat(restartPrompt.getLastStatusAt()).isEqualTo(shownAgainAt);
        verify(deviceOsStateRepository).save(deviceOsState);
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_statusNotNewerThanTheStoredOne_ignoredAsADuplicate() {
        // setup
        OsUpdateRestartPrompt storedPrompt = storedPrompt(null);
        storedPrompt.setPostponeCount(1);
        storedPrompt.setLastStatusAt(POSTPONED_AT);
        deviceOsState.setRestartPrompt(storedPrompt);
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.POSTPONED), POSTPONED_AT);

        // verifications
        assertThat(deviceOsState.getRestartPrompt().getPostponeCount()).isEqualTo(1);
        verify(deviceOsStateRepository, never()).save(any());
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_restartNowDeliveredAgainWithItsNanosecondTime_ignoredAndNoSecondForcedRestart() {
        // setup
        Instant natsTime = Instant.parse("2026-12-10T12:32:48.356539126Z");
        OsUpdateRestartPrompt storedPrompt = storedPrompt(null);
        storedPrompt.setLastStatusAt(Instant.parse("2026-12-10T12:32:48.356Z"));
        deviceOsState.setRestartPrompt(storedPrompt);
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.RESTART_NOW), natsTime);

        // verifications
        verify(deviceOsStateRepository, never()).save(any());
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_firstStatusIsALater_promptStartedCountedAndBothCommandsHeld() {
        // setup
        givenStoredState();
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.POSTPONED), FIRST_ASKED_AT);

        // verifications
        OsUpdateRestartPrompt restartPrompt = deviceOsState.getRestartPrompt();
        assertThat(restartPrompt.getFirstAskedAt()).isEqualTo(FIRST_ASKED_AT);
        assertThat(restartPrompt.getPostponeCount()).isEqualTo(1);
        verify(deliveryDispatcher, times(2)).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        List<OsUpdateRestartMode> modes = deliverySeedCaptor.getAllValues().stream()
                .map(seed -> ((OsUpdateRestartDeliverySeed) seed).getMode())
                .toList();
        assertThat(modes).containsExactly(OsUpdateRestartMode.FORCE, OsUpdateRestartMode.ASK);
        assertThat(heldUntilCaptor.getAllValues())
                .containsExactly(DEADLINE_AT, FIRST_ASKED_AT.plus(Duration.ofDays(1)));
    }

    @Test
    void applyRestartStatus_noRouteReachesTheDevice_promptSavedAndNothingHeld() {
        // setup
        givenStoredState();
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(false);

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.POSTPONED), FIRST_ASKED_AT);

        // verifications
        verify(deviceOsStateRepository).save(deviceOsState);
        assertThat(deviceOsState.getRestartPrompt().getPostponeCount()).isEqualTo(1);
        assertThat(deviceOsState.getRestartPrompt().getDeadlineRequestId()).isNull();
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_saveLostToAReportOfTheDevice_commandsHeldBeforeAndTheFailurePropagates() {
        // setup
        givenStoredState();
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);
        when(deviceOsStateRepository.save(deviceOsState))
                .thenThrow(new OptimisticLockingFailureException("state replaced by a report"));

        // execution
        assertThrows(OptimisticLockingFailureException.class, () -> service.applyRestartStatus(
                MACHINE_ID, status(OsUpdateRestartStatusMessage.State.ASKED), FIRST_ASKED_AT));

        // verifications
        InOrder inOrder = inOrder(deliveryDispatcher, deviceOsStateRepository);
        inOrder.verify(deliveryDispatcher).schedule(any(), any());
        inOrder.verify(deviceOsStateRepository).save(deviceOsState);
    }

    @Test
    void applyRestartStatus_deadlineRestartDroppedByTheAgent_heldAgainAtOnce() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(restartPrompt);
        givenStoredState();
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);
        Instant droppedAt = DEADLINE_AT.plus(Duration.ofHours(2));

        // execution
        service.applyRestartStatus(MACHINE_ID, dropped(DEADLINE_REQUEST_ID), droppedAt);

        // verifications
        assertThat(restartPrompt.getDeadlineAt()).isEqualTo(droppedAt);
        assertThat(restartPrompt.getDeadlineRequestId()).isEqualTo(DEADLINE_REQUEST_ID);
        assertThat(restartPrompt.getLastStatusAt()).isEqualTo(droppedAt);
        assertThat(restartPrompt.getPostponeCount()).isZero();
        verify(deliveryDispatcher).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getRequestId()).isEqualTo(DEADLINE_REQUEST_ID);
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.FORCE);
        assertThat(seed.getCountdownSeconds()).isEqualTo(COUNTDOWN_SECONDS);
        assertThat(heldUntilCaptor.getValue()).isEqualTo(droppedAt);
        verify(deviceOsStateRepository).save(deviceOsState);
    }

    @Test
    void applyRestartStatus_droppedDeliveredAgain_nothingHeldAgain() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        Instant droppedAt = DEADLINE_AT.plus(Duration.ofHours(2));
        restartPrompt.setLastStatusAt(droppedAt);
        deviceOsState.setRestartPrompt(restartPrompt);
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, dropped(DEADLINE_REQUEST_ID), droppedAt.plusNanos(500));

        // verifications
        verify(deviceOsStateRepository, never()).save(any());
        verifyNoInteractions(deliveryDispatcher, osUpdatePolicyRepository);
    }

    @Test
    void applyRestartStatus_droppedRestartIsNotTheDeadlineRestart_nothingHeldAndNoPromptOpened() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(restartPrompt);
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, dropped(RESTART_NOW_REQUEST_ID), DEADLINE_AT.plusSeconds(60));

        // verifications
        assertThat(restartPrompt.getLastStatusAt()).isEqualTo(FIRST_ASKED_AT);
        verify(deviceOsStateRepository, never()).save(any());
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_droppedRestartIsNotTheDeadlineRestart_itsEndStoredToo() {
        // setup
        givenStoredState();
        MachineDelivery droppedRestart = MachineDelivery.builder().targetId(RESTART_NOW_REQUEST_ID).build();
        when(deliveryTracker.find(DeliveryType.OS_UPDATE_RESTART, RESTART_NOW_REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(droppedRestart));

        // execution
        service.applyRestartStatus(MACHINE_ID, dropped(RESTART_NOW_REQUEST_ID), POSTPONED_AT);

        // verifications
        verify(natsAudit).recordRestartDropped(droppedRestart);
    }

    @Test
    void applyRestartStatus_droppedOnADeviceWithNoPrompt_noPromptOpened() {
        // setup
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, dropped("technician-restart-1"), FIRST_ASKED_AT);

        // verifications
        assertThat(deviceOsState.getRestartPrompt()).isNull();
        verify(deviceOsStateRepository, never()).save(any());
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void endPrompt_restartDone_heldPromptAndHeldRestartWithdrawn() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);

        // execution
        service.endPrompt(MACHINE_ID, restartPrompt, "the device restarted");

        // verifications
        verify(deliveryTracker).cancel(DeliveryType.OS_UPDATE_RESTART, REQUEST_ID, MACHINE_ID, "the device restarted");
        verify(deliveryTracker).cancel(
                DeliveryType.OS_UPDATE_RESTART, DEADLINE_REQUEST_ID, MACHINE_ID, "the device restarted");
    }

    @Test
    void endPrompt_noRestartHeldForADeadline_onlyTheHeldPromptWithdrawn() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(null);

        // execution
        service.endPrompt(MACHINE_ID, restartPrompt, "the device restarted");

        // verifications
        verify(deliveryTracker).cancel(DeliveryType.OS_UPDATE_RESTART, REQUEST_ID, MACHINE_ID, "the device restarted");
        verifyNoMoreInteractions(deliveryTracker);
    }

    @Test
    void holdDeadlineRestartAgainIfOver_deviceOfflineTheWholeWindowAfterTheDeadline_deadlineHeldAgainFromTheReport() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(restartPrompt);
        Instant reportedAt = DEADLINE_AT.plus(RECONNECT_WINDOW).plusSeconds(1);
        deviceOsState.setReceivedAt(reportedAt);
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);
        Instant newDeadlineAt = reportedAt.plusSeconds(THREE_DAYS);

        // execution
        service.holdDeadlineRestartAgainIfOver(deviceOsState);

        // verifications
        assertThat(restartPrompt.getDeadlineAt()).isEqualTo(newDeadlineAt);
        assertThat(restartPrompt.getDeadlineRequestId()).isEqualTo(DEADLINE_REQUEST_ID);
        assertThat(restartPrompt.getFirstAskedAt()).isEqualTo(FIRST_ASKED_AT);
        verify(deliveryDispatcher).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getTargetId()).isEqualTo(DEADLINE_REQUEST_ID);
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.FORCE);
        assertThat(seed.getValidUntil()).isEqualTo(newDeadlineAt.plus(RECONNECT_WINDOW));
        assertThat(heldUntilCaptor.getValue()).isEqualTo(newDeadlineAt);
        verify(deviceOsStateRepository, never()).save(any());
    }

    @Test
    void holdDeadlineRestartAgainIfOver_agentTookTheDeadlineRestartAndWindowsStillWaits_notHeldAgain() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(restartPrompt);
        deviceOsState.setReceivedAt(DEADLINE_AT.plus(RECONNECT_WINDOW).plusSeconds(1));
        MachineDelivery takenRestart = MachineDelivery.builder().ackedAt(DEADLINE_AT).build();
        when(deliveryTracker.find(DeliveryType.OS_UPDATE_RESTART, DEADLINE_REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(takenRestart));

        // execution
        service.holdDeadlineRestartAgainIfOver(deviceOsState);

        // verifications
        assertThat(restartPrompt.getDeadlineAt()).isEqualTo(DEADLINE_AT);
        verifyNoInteractions(osUpdatePolicyRepository, deliveryDispatcher);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 14_401})
    void holdDeadlineRestartAgainIfOver_deadlineRestartFailedOnTheAgent_heldAgainAtTheReport(long secondsAfterTheDeadline) {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(restartPrompt);
        Instant reportedAt = DEADLINE_AT.plusSeconds(secondsAfterTheDeadline);
        deviceOsState.setReceivedAt(reportedAt);
        MachineDelivery failedRestart = MachineDelivery.builder()
                .ackedAt(DEADLINE_AT)
                .failure(DeliveryFailure.AGENT_ERROR)
                .build();
        when(deliveryTracker.find(DeliveryType.OS_UPDATE_RESTART, DEADLINE_REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(failedRestart));
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);

        // execution
        service.holdDeadlineRestartAgainIfOver(deviceOsState);

        // verifications
        assertThat(restartPrompt.getDeadlineAt()).isEqualTo(reportedAt);
        assertThat(restartPrompt.getDeadlineRequestId()).isEqualTo(DEADLINE_REQUEST_ID);
        verify(deliveryDispatcher).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.FORCE);
        assertThat(seed.getCountdownSeconds()).isEqualTo(COUNTDOWN_SECONDS);
        assertThat(heldUntilCaptor.getValue()).isEqualTo(reportedAt);
    }

    @Test
    void holdDeadlineRestartAgainIfOver_deadlineRestartFailedOnTheAgentAndThePolicyHasNoDeadlineAnyMore_nothingHeld() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(restartPrompt);
        deviceOsState.setReceivedAt(DEADLINE_AT.plusSeconds(60));
        MachineDelivery failedRestart = MachineDelivery.builder().failure(DeliveryFailure.AGENT_ERROR).build();
        when(deliveryTracker.find(DeliveryType.OS_UPDATE_RESTART, DEADLINE_REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(failedRestart));
        givenPolicy(null, null);

        // execution
        service.holdDeadlineRestartAgainIfOver(deviceOsState);

        // verifications
        assertThat(restartPrompt.getDeadlineAt()).isNull();
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void holdDeadlineRestartAgainIfOver_deadlineRestartStillWaitingWithinTheWindow_nothingHeld() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(restartPrompt);
        deviceOsState.setReceivedAt(DEADLINE_AT.plusSeconds(60));
        when(deliveryTracker.find(DeliveryType.OS_UPDATE_RESTART, DEADLINE_REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(MachineDelivery.builder().build()));

        // execution
        service.holdDeadlineRestartAgainIfOver(deviceOsState);

        // verifications
        assertThat(restartPrompt.getDeadlineAt()).isEqualTo(DEADLINE_AT);
        verifyNoInteractions(osUpdatePolicyRepository, deliveryDispatcher);
    }

    @Test
    void holdDeadlineRestartAgainIfOver_reconnectWindowAfterTheDeadlineNotOverYet_nothingHeld() {
        // setup
        deviceOsState.setRestartPrompt(storedPrompt(DEADLINE_AT));
        deviceOsState.setReceivedAt(DEADLINE_AT.plus(RECONNECT_WINDOW));

        // execution
        service.holdDeadlineRestartAgainIfOver(deviceOsState);

        // verifications
        assertThat(deviceOsState.getRestartPrompt().getDeadlineAt()).isEqualTo(DEADLINE_AT);
        verifyNoInteractions(osUpdatePolicyRepository, deliveryDispatcher);
    }

    @Test
    void holdDeadlineRestartAgainIfOver_deadlineNotDueYet_noDeliveryReadAndNothingHeld() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(restartPrompt);
        deviceOsState.setReceivedAt(DEADLINE_AT.minusSeconds(1));

        // execution
        service.holdDeadlineRestartAgainIfOver(deviceOsState);

        // verifications
        assertThat(restartPrompt.getDeadlineAt()).isEqualTo(DEADLINE_AT);
        verifyNoInteractions(deliveryTracker, osUpdatePolicyRepository, deliveryDispatcher);
    }

    @Test
    void holdDeadlineRestartAgainIfOver_promptWithoutADeadline_nothingHeld() {
        // setup
        deviceOsState.setRestartPrompt(storedPrompt(null));
        deviceOsState.setReceivedAt(DEADLINE_AT.plus(Duration.ofDays(30)));

        // execution
        service.holdDeadlineRestartAgainIfOver(deviceOsState);

        // verifications
        verifyNoInteractions(deliveryTracker, osUpdatePolicyRepository, deliveryDispatcher);
    }

    @Test
    void holdDeadlineRestartAgain_deviceNowInAPolicyWithADeadline_oldRestartWithdrawnAndTheNewDeadlineHeld() {
        // setup
        Instant firstAskedAt = Instant.now().minus(Duration.ofHours(1));
        OsUpdateRestartPrompt restartPrompt = storedPrompt(firstAskedAt.plusSeconds(TWELVE_HOURS));
        restartPrompt.setFirstAskedAt(firstAskedAt);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(restartPrompt);
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);
        Instant newDeadlineAt = firstAskedAt.plusSeconds(THREE_DAYS);

        // execution
        service.holdDeadlineRestartAgain(deviceOsState);

        // verifications
        InOrder withdrawnBeforeHeld = inOrder(deliveryTracker, deliveryDispatcher);
        withdrawnBeforeHeld.verify(deliveryTracker).cancel(DeliveryType.OS_UPDATE_RESTART, DEADLINE_REQUEST_ID,
                MACHINE_ID, "the OS update policy of the device changed");
        withdrawnBeforeHeld.verify(deliveryDispatcher).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getTargetId()).isEqualTo(DEADLINE_REQUEST_ID);
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.FORCE);
        assertThat(seed.getCountdownSeconds()).isEqualTo(COUNTDOWN_SECONDS);
        assertThat(heldUntilCaptor.getValue()).isEqualTo(newDeadlineAt);
        assertThat(restartPrompt.getDeadlineAt()).isEqualTo(newDeadlineAt);
        assertThat(restartPrompt.getRestartDeadlineSeconds()).isEqualTo(THREE_DAYS);
        assertThat(restartPrompt.getRestartCountdownSeconds()).isEqualTo(COUNTDOWN_SECONDS);
        assertThat(restartPrompt.getDeadlineRequestId()).isEqualTo(DEADLINE_REQUEST_ID);
        verify(deviceOsStateRepository, never()).save(any());
    }

    @Test
    void holdDeadlineRestartAgain_deviceNowInNoPolicy_oldRestartWithdrawnAndNothingHeld() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        deviceOsState.setRestartPrompt(restartPrompt);

        // execution
        service.holdDeadlineRestartAgain(deviceOsState);

        // verifications
        verify(deliveryTracker).cancel(DeliveryType.OS_UPDATE_RESTART, DEADLINE_REQUEST_ID, MACHINE_ID,
                "the OS update policy of the device changed");
        assertThat(restartPrompt.getDeadlineAt()).isNull();
        assertThat(restartPrompt.getRestartDeadlineSeconds()).isNull();
        assertThat(restartPrompt.getRestartCountdownSeconds()).isNull();
        assertThat(restartPrompt.getDeadlineRequestId()).isNull();
        verifyNoInteractions(deliveryDispatcher);
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, 86_400})
    void holdDeadlineRestartAgain_newDeadlineOverAlready_heldAFullDeadlineFromNowNotAtOnce(long secondsOver) {
        // setup
        Instant firstAskedAt = Instant.now().minusSeconds(THREE_DAYS + secondsOver);
        OsUpdateRestartPrompt restartPrompt = storedPrompt(null);
        restartPrompt.setFirstAskedAt(firstAskedAt);
        deviceOsState.setRestartPrompt(restartPrompt);
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);
        Instant before = Instant.now();

        // execution
        service.holdDeadlineRestartAgain(deviceOsState);

        // verifications
        Instant after = Instant.now();
        verify(deliveryDispatcher).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        assertThat(heldUntilCaptor.getValue())
                .isBetween(before.plusSeconds(THREE_DAYS), after.plusSeconds(THREE_DAYS));
        assertThat(restartPrompt.getDeadlineAt()).isEqualTo(heldUntilCaptor.getValue());
        assertThat(restartPrompt.getDeadlineRequestId()).isEqualTo(DEADLINE_REQUEST_ID);
    }

    @Test
    void holdDeadlineRestartAgain_laterPressedForTheDeadlineAndTheDeadlineRemoved_askedAgainADayAfterTheLater() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        restartPrompt.setPostponeCount(1);
        restartPrompt.setLastPostponedAt(POSTPONED_AT);
        restartPrompt.setLastStatusAt(POSTPONED_AT);
        deviceOsState.setRestartPrompt(restartPrompt);
        givenPolicy(null, null);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);
        Instant askAgainAt = POSTPONED_AT.plus(OsUpdateRestartPromptService.ASK_AGAIN_AFTER);

        // execution
        service.holdDeadlineRestartAgain(deviceOsState);

        // verifications
        verify(deliveryTracker).cancel(DeliveryType.OS_UPDATE_RESTART, DEADLINE_REQUEST_ID, MACHINE_ID,
                "the OS update policy of the device changed");
        verify(deliveryDispatcher).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getTargetId()).isEqualTo(REQUEST_ID);
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.ASK);
        assertThat(heldUntilCaptor.getValue()).isEqualTo(askAgainAt);
        assertThat(restartPrompt.getAskAgainAt()).isEqualTo(askAgainAt);
    }

    @Test
    void holdDeadlineRestartAgain_promptShownSinceTheLaterAndTheDeadlineRemoved_notAskedAgain() {
        // setup
        OsUpdateRestartPrompt restartPrompt = storedPrompt(DEADLINE_AT);
        restartPrompt.setDeadlineRequestId(DEADLINE_REQUEST_ID);
        restartPrompt.setLastPostponedAt(POSTPONED_AT);
        restartPrompt.setLastStatusAt(POSTPONED_AT.plus(Duration.ofDays(1)));
        deviceOsState.setRestartPrompt(restartPrompt);
        givenPolicy(null, null);

        // execution
        service.holdDeadlineRestartAgain(deviceOsState);

        // verifications
        assertThat(restartPrompt.getAskAgainAt()).isNull();
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void holdDeadlineRestartAgain_deviceWaitsForNoRestart_nothingWithdrawnOrHeld() {
        // execution
        service.holdDeadlineRestartAgain(deviceOsState);

        // verifications
        verifyNoInteractions(osUpdatePolicyRepository, deliveryTracker, deliveryDispatcher);
    }

    private void auditRunsTheWork() {
        lenient().doAnswer(answerVoid(Runnable::run)).when(natsAudit).askToRestart(any());
        lenient().doAnswer(answerVoid((Object _, Object _, Runnable restart) -> restart.run()))
                .when(natsAudit).restartNow(any(), any(), any());
        lenient().doAnswer(answerVoid((Object _, Object _, Object _, Runnable restart) -> restart.run()))
                .when(natsAudit).restartAtDeadline(any(), any(), any(), any());
    }

    private void givenStoredState() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID))
                .thenReturn(Optional.of(deviceOsState));
    }

    private void givenPolicy(Long restartDeadlineSeconds, Integer restartCountdownSeconds) {
        deviceOsState.setOsUpdatePolicyId(POLICY_ID);
        OsUpdatePolicy osUpdatePolicy = OsUpdatePolicy.builder()
                .id(POLICY_ID)
                .tenantId(TENANT_ID)
                .restartDeadlineSeconds(restartDeadlineSeconds)
                .restartCountdownSeconds(restartCountdownSeconds)
                .build();
        when(osUpdatePolicyRepository.findByTenantIdAndId(TENANT_ID, POLICY_ID))
                .thenReturn(Optional.of(osUpdatePolicy));
    }

    private static OsUpdateRestartPrompt storedPrompt(Instant deadlineAt) {
        return OsUpdateRestartPrompt.builder()
                .requestId(REQUEST_ID)
                .firstAskedAt(FIRST_ASKED_AT)
                .deadlineAt(deadlineAt)
                .lastStatusAt(FIRST_ASKED_AT)
                .build();
    }

    private static OsUpdateRestartStatusMessage dropped(String requestId) {
        return OsUpdateRestartStatusMessage.builder()
                .requestId(requestId)
                .state(OsUpdateRestartStatusMessage.State.DROPPED)
                .build();
    }

    private static OsUpdateRestartStatusMessage status(OsUpdateRestartStatusMessage.State state) {
        return OsUpdateRestartStatusMessage.builder()
                .requestId(REQUEST_ID)
                .state(state)
                .build();
    }
}
