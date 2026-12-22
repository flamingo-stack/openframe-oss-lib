package com.openframe.client.listener.packageadopt;

import com.openframe.client.listener.packageupdate.PackageUpdateDeviceStateReducer;
import com.openframe.client.listener.packageupdate.PackageUpdateExecutionRecorder;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.software.PackageUpdateDeviceState;
import com.openframe.data.document.rmm.software.PackageUpdateRequest;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareActionStatus;
import com.openframe.data.nats.packageadopt.PackageAdoptStatusMessage;
import com.openframe.data.nats.packageadopt.PackageAdoptStatusMessage.Outcome;
import com.openframe.data.nats.packageadopt.PackageAdoptStatusMessage.State;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.PackageUpdateDeviceStateRepository;
import com.openframe.data.repository.rmm.PackageUpdateRequestRepository;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.track.DeliveryTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Component
@ConditionalOnProperty(name = "openframe.rmm.software.enabled", havingValue = "true")
@RequiredArgsConstructor
public class PackageAdoptStatusProcessor {

    static final String ADOPTED_SUMMARY = "Adopted.";
    static final String ADOPTED_IN_PLACE_SUMMARY = "Adopted in place.";
    static final String REINSTALLED_SUMMARY = "Reinstalled.";
    static final String ALREADY_MANAGED_SUMMARY = "Already managed by Homebrew.";
    static final String RESTART_HINT = " Restart the app.";
    static final String FAILED_ERROR = "Adoption failed";
    private static final String NOT_SUPPORTED_REASON = "NOT_SUPPORTED";

    private final MachineRepository machineRepository;
    private final PackageUpdateRequestRepository packageUpdateRequestRepository;
    private final PackageUpdateDeviceStateRepository packageUpdateDeviceStateRepository;
    private final PackageUpdateExecutionRecorder packageUpdateExecutionRecorder;
    private final DeliveryTracker deliveryTracker;

    public void process(String machineId, PackageAdoptStatusMessage event) {
        String requestId = event.getRequestId();
        PackageUpdateRequest request = adoptRequestOf(machineId, requestId);
        if (request == null) {
            log.info("[package-adopt] status {} for requestId={} machineId={} without an adopt request — ignored",
                    event.getState(), requestId, machineId);
            return;
        }
        if (event.getState() == State.DONE) {
            String summary = doneSummaryOf(event);
            complete(request, machineId, summary);
            return;
        }
        fail(request, machineId, event);
    }

    public void failByEngine(PackageUpdateRequest request, String machineId, String error) {
        String requestId = request.getRequestId();
        if (!failInProgress(request, machineId, error)) {
            log.info("[package-adopt] engine failure for requestId={} machineId={} not adopting any more — ignored",
                    requestId, machineId);
            return;
        }
        DeliveryFailure failure = deliveryTracker.find(DeliveryType.PACKAGE_ADOPT, requestId, machineId)
                .map(MachineDelivery::getFailure)
                .orElse(null);
        packageUpdateExecutionRecorder.recordAdoptUndelivered(request, machineId, error, failure);
        rollUp(request);
        log.warn("[package-adopt] adoption failed by the engine requestId={} machineId={} softwareId={} error={}",
                requestId, machineId, request.getSoftwareId(), error);
    }

    private PackageUpdateRequest adoptRequestOf(String machineId, String requestId) {
        Machine machine = machineRepository.findByMachineId(machineId).orElse(null);
        if (machine == null) {
            log.warn("[package-adopt] report for unknown machine {} requestId={} — ignoring", machineId, requestId);
            return null;
        }
        String tenantId = machine.getTenantId();
        return packageUpdateRequestRepository.findByTenantIdAndRequestId(tenantId, requestId)
                .filter(request -> request.getAction() == SoftwareAction.ADOPT)
                .orElse(null);
    }

    private static String doneSummaryOf(PackageAdoptStatusMessage event) {
        Outcome outcome = event.getOutcome();
        String summary = outcome == null ? ADOPTED_SUMMARY : switch (outcome) {
            case ADOPTED_IN_PLACE -> ADOPTED_IN_PLACE_SUMMARY;
            case REINSTALLED -> REINSTALLED_SUMMARY;
            case ALREADY_MANAGED -> ALREADY_MANAGED_SUMMARY;
        };
        return Boolean.TRUE.equals(event.getRestartRequired()) ? summary + RESTART_HINT : summary;
    }

    // the shape of an engine error: "<reason>: <text>", or the reason alone
    private static String failedErrorOf(PackageAdoptStatusMessage event) {
        String message = event.getMessage();
        String reason = event.getReason();
        if (!hasText(reason)) {
            return hasText(message) ? message : FAILED_ERROR;
        }
        return hasText(message) ? reason + ": " + message : reason;
    }

    private void complete(PackageUpdateRequest request, String machineId, String summary) {
        String requestId = request.getRequestId();
        boolean completed = packageUpdateDeviceStateRepository.finishInProgress(request.getTenantId(), requestId,
                machineId, SoftwareActionStatus.COMPLETED, null);
        if (!completed) {
            log.info("[package-adopt] DONE for requestId={} machineId={} that is not adopting any more — ignored",
                    requestId, machineId);
            return;
        }
        packageUpdateExecutionRecorder.recordDone(request, machineId, summary);
        rollUp(request);
        deliveryTracker.done(DeliveryType.PACKAGE_ADOPT, requestId, machineId);
        log.info("[package-adopt] adopted requestId={} machineId={} softwareId={}", requestId, machineId,
                request.getSoftwareId());
    }

    private void fail(PackageUpdateRequest request, String machineId, PackageAdoptStatusMessage event) {
        String requestId = request.getRequestId();
        String error = failedErrorOf(event);
        if (!failInProgress(request, machineId, error)) {
            log.info("[package-adopt] FAILED for requestId={} machineId={} that is not adopting any more — ignored",
                    requestId, machineId);
            return;
        }
        if (NOT_SUPPORTED_REASON.equals(event.getReason())) {
            packageUpdateExecutionRecorder.recordNotSupported(request, machineId, error);
        } else {
            packageUpdateExecutionRecorder.recordFailed(request, machineId, error);
        }
        rollUp(request);
        deliveryTracker.find(DeliveryType.PACKAGE_ADOPT, requestId, machineId)
                .map(MachineDelivery::getDispatchId)
                .map(dispatchId -> new DeliveryRef(DeliveryType.PACKAGE_ADOPT, requestId, dispatchId))
                .ifPresent(delivery -> deliveryTracker.fail(delivery, machineId, error));
        log.warn("[package-adopt] adoption failed requestId={} machineId={} softwareId={} error={}",
                requestId, machineId, request.getSoftwareId(), error);
    }

    private boolean failInProgress(PackageUpdateRequest request, String machineId, String error) {
        return packageUpdateDeviceStateRepository.finishInProgress(request.getTenantId(),
                request.getRequestId(), machineId, SoftwareActionStatus.FAILED, error);
    }

    public void rollUp(PackageUpdateRequest request) {
        String tenantId = request.getTenantId();
        String requestId = request.getRequestId();
        List<PackageUpdateDeviceState> all = packageUpdateDeviceStateRepository.findByTenantIdAndRequestId(tenantId, requestId);
        SoftwareActionStatus rolled = PackageUpdateDeviceStateReducer.rollUpStatus(all);
        if (rolled == null || rolled == request.getStatus()) {
            return;
        }
        log.info("[package-adopt] request status requestId={} {} -> {}", requestId, request.getStatus(), rolled);
        request.setStatus(rolled);
        request.setUpdatedAt(Instant.now());
        packageUpdateRequestRepository.save(request);
    }
}
