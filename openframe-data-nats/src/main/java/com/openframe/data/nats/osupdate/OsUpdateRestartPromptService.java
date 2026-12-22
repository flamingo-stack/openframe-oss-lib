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
import com.openframe.delivery.track.DeliveryTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

// The restart prompt of a device: the user's answers are kept on its OS state, the next prompt is held for its
// moment and, when the device's policy has a deadline, the restart without Later is held for the deadline.
@Slf4j
@Service
@RequiredArgsConstructor
public class OsUpdateRestartPromptService {

    static final Duration ASK_AGAIN_AFTER = Duration.ofDays(1);
    private static final String DEADLINE = "deadline";
    private static final String RESTART_NOW = "restart-now";

    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdatePolicyRepository osUpdatePolicyRepository;
    private final DeliveryRouter deliveryRouter;
    private final DeliveryDispatcher deliveryDispatcher;
    private final DeliveryTracker deliveryTracker;
    private final TenantIdProvider tenantIdProvider;
    private final NatsAudit natsAudit;

    // How long a forced restart waits for an offline device: once over, the agent and the delivery drop it.
    @Value("${openframe.rmm.os-update.restart.reconnect-window:PT4H}")
    private Duration reconnectWindow;

    // osUpdateRestartStatusMessage: with a requestId and a state.
    // WARNING: the commands are held before the prompt is saved: a write lost to a report of the device is thrown and
    // the status delivered again holds them again, on the same rows.
    public void applyRestartStatus(String machineId, OsUpdateRestartStatusMessage osUpdateRestartStatusMessage,
                                   Instant receivedAt) {
        String tenantId = tenantIdProvider.getTenantId();
        // WARNING: Mongo keeps milliseconds. A status delivered again keeps its NATS time in nanoseconds and would
        // look newer than the stored one: a second FORCE restart, one more postpone.
        Instant statusAt = receivedAt.truncatedTo(ChronoUnit.MILLIS);
        deviceOsStateRepository.findByTenantIdAndMachineId(tenantId, machineId).ifPresentOrElse(
                deviceOsState -> applyRestartStatus(deviceOsState, osUpdateRestartStatusMessage, statusAt),
                () -> log.warn("OS update restart status of a device with no OS report machineId={}", machineId));
    }

    // The prompt is over: Windows needs no restart any more, or the device left OS update management. A prompt or a
    // restart still held is withdrawn.
    public void endPrompt(String machineId, OsUpdateRestartPrompt restartPrompt, String reason) {
        String requestId = restartPrompt.getRequestId();
        String deadlineRequestId = restartPrompt.getDeadlineRequestId();
        deliveryTracker.cancel(DeliveryType.OS_UPDATE_RESTART, requestId, machineId, reason);
        if (deadlineRequestId != null) {
            deliveryTracker.cancel(DeliveryType.OS_UPDATE_RESTART, deadlineRequestId, machineId, reason);
        }
        log.info("OS update restart prompt ended requestId={} machineId={} postponeCount={} reason={}",
                requestId, machineId, restartPrompt.getPostponeCount(), reason);
    }

    // The restart held for the deadline never reached the agent: the device was offline the whole reconnect window
    // after it. Windows still waits for the restart, so the deadline of the device's policy is held again from the
    // report. A restart the agent answered with an error is held again at once: the deadline was over already.
    // The caller saves the state.
    public void holdDeadlineRestartAgainIfOver(DeviceOsState deviceOsState) {
        OsUpdateRestartPrompt restartPrompt = deviceOsState.getRestartPrompt();
        Instant reportedAt = deviceOsState.getReceivedAt();
        if (!isDeadlineDue(restartPrompt, reportedAt)) {
            return;
        }
        Optional<MachineDelivery> deadlineRestart = findDeadlineRestart(deviceOsState);
        boolean failedOnTheAgent = deadlineRestart.filter(OsUpdateRestartPromptService::isFailedOnTheAgent).isPresent();
        boolean taken = deadlineRestart.filter(OsUpdateRestartPromptService::isTaken).isPresent();
        if (!failedOnTheAgent && (!isDeadlineRestartOver(restartPrompt, reportedAt) || taken)) {
            return;
        }
        if (failedOnTheAgent) {
            holdDeadlineRestartAt(deviceOsState, restartPrompt, reportedAt);
            return;
        }
        followPolicy(deviceOsState, restartPrompt, reportedAt);
        restartPrompt.setDeadlineRequestId(null);
        holdDeadlineRestart(deviceOsState, restartPrompt);
    }

    // The device changed its policy or its policy the restart deadline: the restart held for the old deadline is
    // withdrawn and the deadline of the policy it has now, counted from the first ask, is held instead. A deadline
    // that is over already counts from now, as the next OS report would: never a forced restart on the save.
    // A device that pressed Later and waits for the deadline is asked again once the deadline no longer comes first.
    // The caller saves the state.
    public void holdDeadlineRestartAgain(DeviceOsState deviceOsState) {
        OsUpdateRestartPrompt restartPrompt = deviceOsState.getRestartPrompt();
        if (restartPrompt == null) {
            return;
        }
        String deadlineRequestId = restartPrompt.getDeadlineRequestId();
        if (deadlineRequestId != null) {
            deliveryTracker.cancel(DeliveryType.OS_UPDATE_RESTART, deadlineRequestId, deviceOsState.getMachineId(),
                    "the OS update policy of the device changed");
        }
        followPolicy(deviceOsState, restartPrompt, restartPrompt.getFirstAskedAt());
        restartPrompt.setDeadlineRequestId(null);
        Instant now = Instant.now();
        Instant deadlineAt = restartPrompt.getDeadlineAt();
        if (deadlineAt != null && deadlineAt.isBefore(now)) {
            restartPrompt.setDeadlineAt(now.plusSeconds(restartPrompt.getRestartDeadlineSeconds()));
        }
        holdDeadlineRestart(deviceOsState, restartPrompt);
        if (isPostponedForTheDeadline(restartPrompt)) {
            restartPrompt.setAskAgainAt(toAskAgainAt(restartPrompt, restartPrompt.getLastPostponedAt()));
            holdNextPrompt(deviceOsState, restartPrompt);
        }
    }

    private void applyRestartStatus(DeviceOsState deviceOsState,
                                    OsUpdateRestartStatusMessage osUpdateRestartStatusMessage, Instant receivedAt) {
        OsUpdateRestartPrompt storedPrompt = deviceOsState.getRestartPrompt();
        if (osUpdateRestartStatusMessage.getState() == OsUpdateRestartStatusMessage.State.DROPPED) {
            applyDropped(deviceOsState, storedPrompt, osUpdateRestartStatusMessage.getRequestId(), receivedAt);
            return;
        }
        if (storedPrompt == null) {
            openPrompt(deviceOsState, osUpdateRestartStatusMessage, receivedAt);
            return;
        }
        if (!receivedAt.isAfter(storedPrompt.getLastStatusAt())) {
            log.debug("OS update restart status not newer than the stored one machineId={}",
                    deviceOsState.getMachineId());
            return;
        }
        OsUpdateRestartStatusMessage.State state = osUpdateRestartStatusMessage.getState();
        applyToPrompt(deviceOsState, storedPrompt, state, receivedAt);
    }

    // Only the deadline restart is held again: a dropped Restart now or a technician's restart is not the prompt's.
    // WARNING: a DROPPED delivered again is not newer than the stored status and holds nothing: the restart held
    // again after it may have been taken already.
    private void applyDropped(DeviceOsState deviceOsState, OsUpdateRestartPrompt storedPrompt, String requestId,
                              Instant receivedAt) {
        String machineId = deviceOsState.getMachineId();
        deliveryTracker.find(DeliveryType.OS_UPDATE_RESTART, requestId, machineId)
                .ifPresent(natsAudit::recordRestartDropped);
        boolean deadlineRestart = storedPrompt != null && requestId.equals(storedPrompt.getDeadlineRequestId());
        if (!deadlineRestart || !receivedAt.isAfter(storedPrompt.getLastStatusAt())) {
            log.info("OS update restart dropped by the agent, nothing held again requestId={} machineId={}",
                    requestId, machineId);
            return;
        }
        storedPrompt.setLastStatusAt(receivedAt);
        holdDeadlineRestartAt(deviceOsState, storedPrompt, receivedAt);
        deviceOsStateRepository.save(deviceOsState);
        log.info("OS update deadline restart dropped by the agent, held again requestId={} machineId={}",
                requestId, machineId);
    }

    // The deadline of the device's policy is over already: its restart is held again for at, unless the policy has
    // no deadline any more.
    private void holdDeadlineRestartAt(DeviceOsState deviceOsState, OsUpdateRestartPrompt restartPrompt, Instant at) {
        followPolicy(deviceOsState, restartPrompt, at);
        if (restartPrompt.getDeadlineAt() != null) {
            restartPrompt.setDeadlineAt(at);
        }
        restartPrompt.setDeadlineRequestId(null);
        holdDeadlineRestart(deviceOsState, restartPrompt);
    }

    // The first status of a prompt may be any state: an ASKED that arrived late or was lost still opens it. The
    // deadline counts from the first ask; only a change of the policy or a restart dropped unsent moves it.
    private void openPrompt(DeviceOsState deviceOsState, OsUpdateRestartStatusMessage osUpdateRestartStatusMessage,
                            Instant receivedAt) {
        String requestId = osUpdateRestartStatusMessage.getRequestId();
        OsUpdateRestartPrompt restartPrompt = startPrompt(deviceOsState, requestId, receivedAt);
        holdDeadlineRestart(deviceOsState, restartPrompt);
        OsUpdateRestartStatusMessage.State state = osUpdateRestartStatusMessage.getState();
        applyToPrompt(deviceOsState, restartPrompt, state, receivedAt);
    }

    private void applyToPrompt(DeviceOsState deviceOsState, OsUpdateRestartPrompt restartPrompt,
                               OsUpdateRestartStatusMessage.State state, Instant receivedAt) {
        restartPrompt.setLastStatusAt(receivedAt);
        switch (state) {
            case ASKED -> restartPrompt.setAskAgainAt(null);
            case POSTPONED -> postpone(deviceOsState, restartPrompt, receivedAt);
            case RESTART_NOW -> restartNow(deviceOsState, restartPrompt, receivedAt);
        }
        deviceOsState.setRestartPrompt(restartPrompt);
        deviceOsStateRepository.save(deviceOsState);
    }

    private OsUpdateRestartPrompt startPrompt(DeviceOsState deviceOsState, String requestId, Instant receivedAt) {
        OsUpdateRestartPrompt restartPrompt = OsUpdateRestartPrompt.builder()
                .requestId(requestId)
                .firstAskedAt(receivedAt)
                .build();
        followPolicy(deviceOsState, restartPrompt, receivedAt);
        return restartPrompt;
    }

    private void followPolicy(DeviceOsState deviceOsState, OsUpdateRestartPrompt restartPrompt, Instant askedAt) {
        Optional<OsUpdatePolicy> osUpdatePolicy = findPolicy(deviceOsState);
        Long restartDeadlineSeconds = osUpdatePolicy.map(OsUpdatePolicy::getRestartDeadlineSeconds).orElse(null);
        Integer restartCountdownSeconds = osUpdatePolicy.map(OsUpdatePolicy::getRestartCountdownSeconds).orElse(null);
        Instant deadlineAt = restartDeadlineSeconds == null ? null : askedAt.plusSeconds(restartDeadlineSeconds);
        restartPrompt.setRestartDeadlineSeconds(restartDeadlineSeconds);
        restartPrompt.setRestartCountdownSeconds(restartCountdownSeconds);
        restartPrompt.setDeadlineAt(deadlineAt);
    }

    private Optional<MachineDelivery> findDeadlineRestart(DeviceOsState deviceOsState) {
        String deadlineRequestId = deviceOsState.getRestartPrompt().getDeadlineRequestId();
        if (deadlineRequestId == null) {
            return Optional.empty();
        }
        return deliveryTracker.find(DeliveryType.OS_UPDATE_RESTART, deadlineRequestId, deviceOsState.getMachineId());
    }

    // WARNING: a restart the agent took is never held again: Windows that still waits for a restart after it (a
    // stuck reboot flag) would be restarted by force once every deadline, for ever. Not DONE: the agent restarts
    // the device before it can answer.
    private static boolean isTaken(MachineDelivery machineDelivery) {
        return machineDelivery.getAckedAt() != null && !isFailedOnTheAgent(machineDelivery);
    }

    private static boolean isFailedOnTheAgent(MachineDelivery machineDelivery) {
        return machineDelivery.getFailure() == DeliveryFailure.AGENT_ERROR;
    }

    // The last answer was Later and no prompt is held for later: the deadline came first.
    private static boolean isPostponedForTheDeadline(OsUpdateRestartPrompt restartPrompt) {
        Instant lastPostponedAt = restartPrompt.getLastPostponedAt();
        return restartPrompt.getAskAgainAt() == null
                && lastPostponedAt != null
                && lastPostponedAt.equals(restartPrompt.getLastStatusAt());
    }

    // A restart not due yet can neither have failed nor been taken: no delivery is read for it.
    private static boolean isDeadlineDue(OsUpdateRestartPrompt restartPrompt, Instant at) {
        Instant deadlineAt = restartPrompt.getDeadlineAt();
        return deadlineAt != null && !deadlineAt.isAfter(at);
    }

    private boolean isDeadlineRestartOver(OsUpdateRestartPrompt restartPrompt, Instant at) {
        Instant deadlineAt = restartPrompt.getDeadlineAt();
        return deadlineAt != null && deadlineAt.plus(reconnectWindow).isBefore(at);
    }

    private void postpone(DeviceOsState deviceOsState, OsUpdateRestartPrompt restartPrompt, Instant postponedAt) {
        Instant askAgainAt = toAskAgainAt(restartPrompt, postponedAt);
        restartPrompt.setPostponeCount(restartPrompt.getPostponeCount() + 1);
        restartPrompt.setLastPostponedAt(postponedAt);
        restartPrompt.setAskAgainAt(askAgainAt);
        holdNextPrompt(deviceOsState, restartPrompt);
    }

    // The restart held for the deadline stays: endPrompt withdraws it once the device no longer needs a restart.
    private void restartNow(DeviceOsState deviceOsState, OsUpdateRestartPrompt restartPrompt, Instant receivedAt) {
        String machineId = deviceOsState.getMachineId();
        restartPrompt.setAskAgainAt(null);
        if (!isReachable(machineId)) {
            return;
        }
        String restartRequestId = toDerivedRequestId(restartPrompt.getRequestId(), RESTART_NOW);
        OsUpdateRestartDeliverySeed restart = OsUpdateRestartDeliverySeed.builder()
                .machineId(machineId)
                .requestId(restartRequestId)
                .mode(OsUpdateRestartMode.FORCE)
                .offlineBehavior(DeliveryOfflineBehavior.RETRY_ON_RECONNECT)
                .reconnectWindowSeconds(reconnectWindow.toSeconds())
                .validUntil(receivedAt.plus(reconnectWindow))
                .build();
        natsAudit.restartNow(deviceOsState, restartRequestId, () -> deliveryDispatcher.dispatch(restart));
        log.info("OS update restart now requestId={} restartRequestId={} machineId={}",
                restartPrompt.getRequestId(), restartRequestId, machineId);
    }

    // Null = the deadline comes first: the restart without Later is held for it already.
    private static Instant toAskAgainAt(OsUpdateRestartPrompt restartPrompt, Instant postponedAt) {
        Instant askAgainAt = postponedAt.plus(ASK_AGAIN_AFTER);
        Instant deadlineAt = restartPrompt.getDeadlineAt();
        boolean beforeDeadline = deadlineAt == null || askAgainAt.isBefore(deadlineAt);
        return beforeDeadline ? askAgainAt : null;
    }

    // WARNING: the same row each time: a prompt held for later replaces the one shown, and the agent takes it as
    // new by its newer sequence.
    private void holdNextPrompt(DeviceOsState deviceOsState, OsUpdateRestartPrompt restartPrompt) {
        String machineId = deviceOsState.getMachineId();
        Instant askAgainAt = restartPrompt.getAskAgainAt();
        if (askAgainAt == null || !isReachable(machineId)) {
            return;
        }
        OsUpdateRestartDeliverySeed nextPrompt = OsUpdateRestartDeliverySeed.builder()
                .machineId(machineId)
                .requestId(restartPrompt.getRequestId())
                .mode(OsUpdateRestartMode.ASK)
                .offlineBehavior(DeliveryOfflineBehavior.RETRY_ON_RECONNECT)
                .build();
        natsAudit.askToRestart(() -> deliveryDispatcher.schedule(nextPrompt, askAgainAt));
        log.info("OS update restart prompt held for later requestId={} machineId={} askAgainAt={} policy={}",
                restartPrompt.getRequestId(), machineId, askAgainAt, deviceOsState.getOsUpdatePolicyId());
    }

    // WARNING: the id is derived from the prompt's requestId, not random: a status delivered again after a lost save
    // holds the restart on the same row instead of leaving a second one that nothing withdraws.
    private void holdDeadlineRestart(DeviceOsState deviceOsState, OsUpdateRestartPrompt restartPrompt) {
        String machineId = deviceOsState.getMachineId();
        Instant deadlineAt = restartPrompt.getDeadlineAt();
        if (deadlineAt == null || !isReachable(machineId)) {
            return;
        }
        Integer countdownSeconds = restartPrompt.getRestartCountdownSeconds();
        String deadlineRequestId = toDerivedRequestId(restartPrompt.getRequestId(), DEADLINE);
        OsUpdateRestartDeliverySeed deadlineRestart = OsUpdateRestartDeliverySeed.builder()
                .machineId(machineId)
                .requestId(deadlineRequestId)
                .mode(OsUpdateRestartMode.FORCE)
                .countdownSeconds(countdownSeconds)
                .offlineBehavior(DeliveryOfflineBehavior.RETRY_ON_RECONNECT)
                .reconnectWindowSeconds(reconnectWindow.toSeconds())
                .validUntil(deadlineAt.plus(reconnectWindow))
                .build();
        natsAudit.restartAtDeadline(machineId, deadlineRequestId, deadlineAt,
                () -> deliveryDispatcher.schedule(deadlineRestart, deadlineAt));
        restartPrompt.setDeadlineRequestId(deadlineRequestId);
        log.info("OS update restart held for the deadline requestId={} deadlineRequestId={} machineId={} "
                + "deadlineAt={}", restartPrompt.getRequestId(), deadlineRequestId, machineId, deadlineAt);
    }

    private static String toDerivedRequestId(String requestId, String purpose) {
        byte[] name = (requestId + purpose).getBytes(StandardCharsets.UTF_8);
        return UUID.nameUUIDFromBytes(name).toString();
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
