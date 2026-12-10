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
import com.openframe.delivery.track.DeliveryTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

// The restart notice of a device: the user's answers are kept on its OS state, the next notice is held for its
// moment and, when the device's policy has a deadline, the restart without Later is held for the deadline.
@Slf4j
@Service
@RequiredArgsConstructor
public class OsUpdateRestartNoticeService {

    static final Duration ASK_AGAIN_AFTER = Duration.ofDays(1);

    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final DeliveryRouter deliveryRouter;
    private final DeliveryDispatcher deliveryDispatcher;
    private final DeliveryTracker deliveryTracker;
    private final TenantIdProvider tenantIdProvider;

    // osUpdateRestartStatusMessage: with a requestId and a state.
    // WARNING: the commands are held before the notice is saved: a write lost to a report of the device is thrown and
    // the status delivered again holds them again, on the same rows.
    public void applyRestartStatus(String machineId, OsUpdateRestartStatusMessage osUpdateRestartStatusMessage,
                                   Instant receivedAt) {
        String tenantId = tenantIdProvider.getTenantId();
        deviceOsStateRepository.findByTenantIdAndMachineId(tenantId, machineId).ifPresentOrElse(
                deviceOsState -> applyRestartStatus(deviceOsState, osUpdateRestartStatusMessage, receivedAt),
                () -> log.warn("OS update restart status of a device with no OS report machineId={}", machineId));
    }

    // The notice is over: Windows needs no restart any more. A notice or a restart still held is withdrawn.
    public void endNotice(String machineId, OsUpdateRestartNotice restartNotice) {
        String requestId = restartNotice.getRequestId();
        String deadlineTargetId = OsUpdateRestartDeliverySeed.deadlineTargetId(requestId);
        deliveryTracker.cancel(DeliveryType.OS_UPDATE_RESTART, requestId, machineId, "the device restarted");
        deliveryTracker.cancel(DeliveryType.OS_UPDATE_RESTART, deadlineTargetId, machineId, "the device restarted");
        log.info("OS update restart notice ended requestId={} machineId={} postponeCount={}",
                requestId, machineId, restartNotice.getPostponeCount());
    }

    private void applyRestartStatus(DeviceOsState deviceOsState,
                                    OsUpdateRestartStatusMessage osUpdateRestartStatusMessage, Instant receivedAt) {
        OsUpdateRestartNotice storedNotice = deviceOsState.getRestartNotice();
        if (storedNotice == null) {
            openNotice(deviceOsState, osUpdateRestartStatusMessage, receivedAt);
            return;
        }
        if (!receivedAt.isAfter(storedNotice.getLastStatusAt())) {
            log.debug("OS update restart status not newer than the stored one machineId={}",
                    deviceOsState.getMachineId());
            return;
        }
        OsUpdateRestartStatusMessage.State state = osUpdateRestartStatusMessage.getState();
        applyToNotice(deviceOsState, storedNotice, state, receivedAt);
    }

    // The first status of a notice may be any state: an ASKED that arrived late or was lost still opens it. The
    // restart is held for the deadline once: the deadline counts from the first ask and never moves.
    private void openNotice(DeviceOsState deviceOsState, OsUpdateRestartStatusMessage osUpdateRestartStatusMessage,
                            Instant receivedAt) {
        String requestId = osUpdateRestartStatusMessage.getRequestId();
        OsUpdateRestartNotice restartNotice = startNotice(deviceOsState, requestId, receivedAt);
        holdDeadlineRestart(deviceOsState, restartNotice);
        OsUpdateRestartStatusMessage.State state = osUpdateRestartStatusMessage.getState();
        applyToNotice(deviceOsState, restartNotice, state, receivedAt);
    }

    private void applyToNotice(DeviceOsState deviceOsState, OsUpdateRestartNotice restartNotice,
                               OsUpdateRestartStatusMessage.State state, Instant receivedAt) {
        restartNotice.setLastStatusAt(receivedAt);
        switch (state) {
            case ASKED -> restartNotice.setAskAgainAt(null);
            case POSTPONED -> postpone(deviceOsState, restartNotice, receivedAt);
        }
        deviceOsState.setRestartNotice(restartNotice);
        deviceOsStateRepository.save(deviceOsState);
    }

    private OsUpdateRestartNotice startNotice(DeviceOsState deviceOsState, String requestId, Instant receivedAt) {
        Instant deadlineAt = findPolicy(deviceOsState)
                .map(OsUpdatePolicy::getRestartDeadlineSeconds)
                .map(receivedAt::plusSeconds)
                .orElse(null);
        return OsUpdateRestartNotice.builder()
                .requestId(requestId)
                .firstAskedAt(receivedAt)
                .deadlineAt(deadlineAt)
                .build();
    }

    private void postpone(DeviceOsState deviceOsState, OsUpdateRestartNotice restartNotice, Instant postponedAt) {
        Instant askAgainAt = toAskAgainAt(restartNotice, postponedAt);
        restartNotice.setPostponeCount(restartNotice.getPostponeCount() + 1);
        restartNotice.setLastPostponedAt(postponedAt);
        restartNotice.setAskAgainAt(askAgainAt);
        holdNextNotice(deviceOsState, restartNotice);
    }

    // Null = the deadline comes first: the restart without Later is held for it already.
    private static Instant toAskAgainAt(OsUpdateRestartNotice restartNotice, Instant postponedAt) {
        Instant askAgainAt = postponedAt.plus(ASK_AGAIN_AFTER);
        Instant deadlineAt = restartNotice.getDeadlineAt();
        boolean beforeDeadline = deadlineAt == null || askAgainAt.isBefore(deadlineAt);
        return beforeDeadline ? askAgainAt : null;
    }

    // WARNING: the same row each time: a notice held for later replaces the one shown, and the agent takes it as
    // new by its newer sequence.
    private void holdNextNotice(DeviceOsState deviceOsState, OsUpdateRestartNotice restartNotice) {
        String machineId = deviceOsState.getMachineId();
        Instant askAgainAt = restartNotice.getAskAgainAt();
        if (askAgainAt == null || !isReachable(machineId)) {
            return;
        }
        OsUpdateRestartDeliverySeed nextNotice = OsUpdateRestartDeliverySeed.builder()
                .machineId(machineId)
                .requestId(restartNotice.getRequestId())
                .mode(OsUpdateRestartMode.ASK)
                .build();
        deliveryDispatcher.schedule(nextNotice, askAgainAt);
        log.info("OS update restart notice held for later requestId={} machineId={} askAgainAt={} policy={}",
                restartNotice.getRequestId(), machineId, askAgainAt, deviceOsState.getOsUpdatePolicyId());
    }

    private void holdDeadlineRestart(DeviceOsState deviceOsState, OsUpdateRestartNotice restartNotice) {
        String machineId = deviceOsState.getMachineId();
        Instant deadlineAt = restartNotice.getDeadlineAt();
        if (deadlineAt == null || !isReachable(machineId)) {
            return;
        }
        Integer countdownSeconds = findPolicy(deviceOsState)
                .map(OsUpdatePolicy::getRestartCountdownSeconds)
                .orElse(null);
        OsUpdateRestartDeliverySeed deadlineRestart = OsUpdateRestartDeliverySeed.builder()
                .machineId(machineId)
                .requestId(restartNotice.getRequestId())
                .mode(OsUpdateRestartMode.FORCE)
                .countdownSeconds(countdownSeconds)
                .deadline(true)
                .build();
        deliveryDispatcher.schedule(deadlineRestart, deadlineAt);
        log.info("OS update restart held for the deadline requestId={} machineId={} deadlineAt={}",
                restartNotice.getRequestId(), machineId, deadlineAt);
    }

    // WARNING: an agent below the version floor of the type never gets the command: nothing is held for it.
    private boolean isReachable(String machineId) {
        boolean reachable = deliveryRouter.reaches(DeliveryType.OS_UPDATE_RESTART, machineId);
        if (!reachable) {
            log.info("OS update restart not held: no delivery route reaches the device machineId={}", machineId);
        }
        return reachable;
    }

    private Optional<OsUpdatePolicy> findPolicy(DeviceOsState deviceOsState) {
        String osUpdatePolicyId = deviceOsState.getOsUpdatePolicyId();
        if (osUpdatePolicyId == null) {
            return Optional.empty();
        }
        return osUpdatePolicyRepository.findByTenantIdAndId(deviceOsState.getTenantId(), osUpdatePolicyId);
    }
}
