package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.document.rmm.osupdate.OsUpdateRestartNotice;
import com.openframe.data.nats.delivery.OsUpdateRestartDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateRestartNoticeServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String REQUEST_ID = "install-request-1";
    private static final String POLICY_ID = "policy-1";
    private static final long THREE_DAYS = Duration.ofDays(3).toSeconds();
    private static final long TWELVE_HOURS = Duration.ofHours(12).toSeconds();
    private static final int COUNTDOWN_SECONDS = 300;
    private static final Instant FIRST_ASKED_AT = Instant.parse("2026-12-10T09:00:00Z");
    private static final Instant POSTPONED_AT = Instant.parse("2026-12-10T09:01:00Z");
    private static final Instant DEADLINE_AT = Instant.parse("2026-12-13T09:00:00Z");

    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private DeliveryRouter deliveryRouter;
    @Mock private DeliveryDispatcher deliveryDispatcher;
    @Mock private DeliveryTracker deliveryTracker;
    @Mock private TenantIdProvider tenantIdProvider;
    @Captor private ArgumentCaptor<DeliverySeed> deliverySeedCaptor;
    @Captor private ArgumentCaptor<Instant> heldUntilCaptor;

    @InjectMocks private OsUpdateRestartNoticeService service;

    private DeviceOsState deviceOsState;

    @BeforeEach
    void setUp() {
        deviceOsState = DeviceOsState.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .build();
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
    void applyRestartStatus_firstNoticeOfADeviceInAPolicyWithADeadline_noticeStartedAndRestartHeldForTheDeadline() {
        // setup
        givenStoredState();
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.ASKED), FIRST_ASKED_AT);

        // verifications
        verify(deviceOsStateRepository).save(deviceOsState);
        OsUpdateRestartNotice restartNotice = deviceOsState.getRestartNotice();
        assertThat(restartNotice.getRequestId()).isEqualTo(REQUEST_ID);
        assertThat(restartNotice.getFirstAskedAt()).isEqualTo(FIRST_ASKED_AT);
        assertThat(restartNotice.getDeadlineAt()).isEqualTo(DEADLINE_AT);
        assertThat(restartNotice.getPostponeCount()).isZero();
        assertThat(restartNotice.getAskAgainAt()).isNull();
        assertThat(restartNotice.getLastStatusAt()).isEqualTo(FIRST_ASKED_AT);
        verify(deliveryDispatcher).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(seed.getRequestId()).isEqualTo(REQUEST_ID);
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.FORCE);
        assertThat(seed.getCountdownSeconds()).isEqualTo(COUNTDOWN_SECONDS);
        assertThat(seed.getTargetId()).isEqualTo(REQUEST_ID + ":deadline");
        assertThat(heldUntilCaptor.getValue()).isEqualTo(DEADLINE_AT);
    }

    @Test
    void applyRestartStatus_firstNoticeOfADeviceInNoPolicy_noticeWithoutADeadlineAndNothingHeld() {
        // setup
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.ASKED), FIRST_ASKED_AT);

        // verifications
        verify(deviceOsStateRepository).save(deviceOsState);
        assertThat(deviceOsState.getRestartNotice().getDeadlineAt()).isNull();
        verifyNoInteractions(osUpdatePolicyRepository, deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_firstNoticeInAPolicyWithoutADeadline_noticeWithoutADeadlineAndNothingHeld() {
        // setup
        givenStoredState();
        givenPolicy(null, null);

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.ASKED), FIRST_ASKED_AT);

        // verifications
        assertThat(deviceOsState.getRestartNotice().getDeadlineAt()).isNull();
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_postponedWithoutADeadline_countedAndTheNextNoticeHeldForADay() {
        // setup
        deviceOsState.setRestartNotice(storedNotice(null));
        givenStoredState();
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);
        Instant askAgainAt = POSTPONED_AT.plus(Duration.ofDays(1));

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.POSTPONED), POSTPONED_AT);

        // verifications
        OsUpdateRestartNotice restartNotice = deviceOsState.getRestartNotice();
        assertThat(restartNotice.getPostponeCount()).isEqualTo(1);
        assertThat(restartNotice.getLastPostponedAt()).isEqualTo(POSTPONED_AT);
        assertThat(restartNotice.getAskAgainAt()).isEqualTo(askAgainAt);
        assertThat(restartNotice.getFirstAskedAt()).isEqualTo(FIRST_ASKED_AT);
        verify(deviceOsStateRepository).save(deviceOsState);
        verify(deliveryDispatcher).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        OsUpdateRestartDeliverySeed seed = (OsUpdateRestartDeliverySeed) deliverySeedCaptor.getValue();
        assertThat(seed.getMode()).isEqualTo(OsUpdateRestartMode.ASK);
        assertThat(seed.getTargetId()).isEqualTo(REQUEST_ID);
        assertThat(seed.getCountdownSeconds()).isNull();
        assertThat(heldUntilCaptor.getValue()).isEqualTo(askAgainAt);
        verifyNoInteractions(osUpdatePolicyRepository);
    }

    @Test
    void applyRestartStatus_postponedWhenTheDeadlineComesBeforeTheNextNotice_countedAndNothingHeld() {
        // setup
        deviceOsState.setRestartNotice(storedNotice(POSTPONED_AT.plusSeconds(TWELVE_HOURS)));
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.POSTPONED), POSTPONED_AT);

        // verifications
        OsUpdateRestartNotice restartNotice = deviceOsState.getRestartNotice();
        assertThat(restartNotice.getPostponeCount()).isEqualTo(1);
        assertThat(restartNotice.getAskAgainAt()).isNull();
        verify(deviceOsStateRepository).save(deviceOsState);
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_noticeHeldForLaterShown_askAgainClearedAndNothingHeldAgain() {
        // setup
        OsUpdateRestartNotice storedNotice = storedNotice(null);
        storedNotice.setPostponeCount(1);
        storedNotice.setAskAgainAt(POSTPONED_AT.plus(Duration.ofDays(1)));
        storedNotice.setLastStatusAt(POSTPONED_AT);
        deviceOsState.setRestartNotice(storedNotice);
        givenStoredState();
        Instant shownAgainAt = POSTPONED_AT.plus(Duration.ofDays(1));

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.ASKED), shownAgainAt);

        // verifications
        OsUpdateRestartNotice restartNotice = deviceOsState.getRestartNotice();
        assertThat(restartNotice.getAskAgainAt()).isNull();
        assertThat(restartNotice.getPostponeCount()).isEqualTo(1);
        assertThat(restartNotice.getFirstAskedAt()).isEqualTo(FIRST_ASKED_AT);
        assertThat(restartNotice.getLastStatusAt()).isEqualTo(shownAgainAt);
        verify(deviceOsStateRepository).save(deviceOsState);
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_restartStarts_momentKeptAndNothingHeld() {
        // setup
        OsUpdateRestartNotice storedNotice = storedNotice(DEADLINE_AT);
        storedNotice.setAskAgainAt(POSTPONED_AT.plus(Duration.ofDays(1)));
        deviceOsState.setRestartNotice(storedNotice);
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.RESTARTING), POSTPONED_AT);

        // verifications
        OsUpdateRestartNotice restartNotice = deviceOsState.getRestartNotice();
        assertThat(restartNotice.getRestartingAt()).isEqualTo(POSTPONED_AT);
        assertThat(restartNotice.getAskAgainAt()).isNull();
        verify(deviceOsStateRepository).save(deviceOsState);
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_restartNowWithoutANotice_noNoticeStarted() {
        // setup
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.RESTARTING), POSTPONED_AT);

        // verifications
        assertThat(deviceOsState.getRestartNotice()).isNull();
        verify(deviceOsStateRepository, never()).save(any());
        verifyNoInteractions(deliveryDispatcher, osUpdatePolicyRepository);
    }

    @Test
    void applyRestartStatus_statusNotNewerThanTheStoredOne_ignoredAsADuplicate() {
        // setup
        OsUpdateRestartNotice storedNotice = storedNotice(null);
        storedNotice.setPostponeCount(1);
        storedNotice.setLastStatusAt(POSTPONED_AT);
        deviceOsState.setRestartNotice(storedNotice);
        givenStoredState();

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.POSTPONED), POSTPONED_AT);

        // verifications
        assertThat(deviceOsState.getRestartNotice().getPostponeCount()).isEqualTo(1);
        verify(deviceOsStateRepository, never()).save(any());
        verifyNoInteractions(deliveryDispatcher);
    }

    @Test
    void applyRestartStatus_firstStatusIsALater_noticeStartedCountedAndBothCommandsHeld() {
        // setup
        givenStoredState();
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(true);

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.POSTPONED), FIRST_ASKED_AT);

        // verifications
        OsUpdateRestartNotice restartNotice = deviceOsState.getRestartNotice();
        assertThat(restartNotice.getFirstAskedAt()).isEqualTo(FIRST_ASKED_AT);
        assertThat(restartNotice.getPostponeCount()).isEqualTo(1);
        verify(deliveryDispatcher, times(2)).schedule(deliverySeedCaptor.capture(), heldUntilCaptor.capture());
        List<OsUpdateRestartMode> modes = deliverySeedCaptor.getAllValues().stream()
                .map(seed -> ((OsUpdateRestartDeliverySeed) seed).getMode())
                .toList();
        assertThat(modes).containsExactly(OsUpdateRestartMode.ASK, OsUpdateRestartMode.FORCE);
        assertThat(heldUntilCaptor.getAllValues())
                .containsExactly(FIRST_ASKED_AT.plus(Duration.ofDays(1)), DEADLINE_AT);
    }

    @Test
    void applyRestartStatus_noRouteReachesTheDevice_noticeSavedAndNothingHeld() {
        // setup
        givenStoredState();
        givenPolicy(THREE_DAYS, COUNTDOWN_SECONDS);
        when(deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, MACHINE_ID)).thenReturn(false);

        // execution
        service.applyRestartStatus(MACHINE_ID, status(OsUpdateRestartStatusMessage.State.POSTPONED), FIRST_ASKED_AT);

        // verifications
        verify(deviceOsStateRepository).save(deviceOsState);
        assertThat(deviceOsState.getRestartNotice().getPostponeCount()).isEqualTo(1);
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
    void endNotice_restartDone_heldNoticeAndHeldRestartWithdrawn() {
        // setup
        OsUpdateRestartNotice restartNotice = storedNotice(DEADLINE_AT);

        // execution
        service.endNotice(MACHINE_ID, restartNotice);

        // verifications
        verify(deliveryTracker).cancel(DeliveryType.OS_UPDATE_RESTART, REQUEST_ID, MACHINE_ID, "the device restarted");
        verify(deliveryTracker).cancel(
                DeliveryType.OS_UPDATE_RESTART, REQUEST_ID + ":deadline", MACHINE_ID, "the device restarted");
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

    private static OsUpdateRestartNotice storedNotice(Instant deadlineAt) {
        return OsUpdateRestartNotice.builder()
                .requestId(REQUEST_ID)
                .firstAskedAt(FIRST_ASKED_AT)
                .deadlineAt(deadlineAt)
                .lastStatusAt(FIRST_ASKED_AT)
                .build();
    }

    private static OsUpdateRestartStatusMessage status(OsUpdateRestartStatusMessage.State state) {
        OsUpdateRestartStatusMessage osUpdateRestartStatusMessage = new OsUpdateRestartStatusMessage();
        osUpdateRestartStatusMessage.setRequestId(REQUEST_ID);
        osUpdateRestartStatusMessage.setState(state);
        return osUpdateRestartStatusMessage;
    }
}
