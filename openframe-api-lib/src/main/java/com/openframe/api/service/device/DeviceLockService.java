package com.openframe.api.service.device;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.rmm.fleet.FleetHostIdResolver;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.rmm.DeviceLockRecorder;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static com.openframe.api.service.device.FleetDeviceActions.isManagedWindows;
import static com.openframe.api.service.device.FleetDeviceActions.isRefusal;
import static com.openframe.data.document.audit.AuditAction.DEVICE_LOCK;

@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class DeviceLockService {

    static final String DEFAULT_LOCK_SCREEN_MESSAGE =
            "This device was locked by your IT provider. Contact them for the BitLocker recovery key to unlock it.";

    private static final Duration FLEET_ANSWER_WINDOW = Duration.ofMinutes(1);

    private final DeviceService deviceService;
    private final FleetHostIdResolver fleetHostIdResolver;
    private final FleetMdmClientProvider fleetMdmClientProvider;
    private final DeviceLockRecorder deviceLockRecorder;

    @Audited(action = DEVICE_LOCK, targetId = "#machineId", storeIfUnchanged = true)
    public Machine lockWindowsDevice(@NotBlank String machineId, @NotBlank String requestedBy) {
        Machine machine = deviceService.findByMachineId(machineId)
                .orElseThrow(() -> new DeviceNotFoundException("Device not found: " + machineId));
        if (!isManagedWindows(machine)) {
            throw new BadRequestException("Only a managed Windows device can be locked");
        }
        long hostId = fleetHostIdResolver.resolve(machineId);
        FleetMdmClient fleet = fleetMdmClientProvider.client();

        DeviceLock lock = pendingLock(DEFAULT_LOCK_SCREEN_MESSAGE, requestedBy);
        MachineWriteResult started = startLock(machineId, lock);
        Machine locking = started.after();
        DeviceLock previousLock = started.before().getLock();
        requestLock(fleet, hostId, locking, previousLock);
        log.info("Lock requested for machineId={}, Fleet host {}", machineId, hostId);
        return locking;
    }

    private static DeviceLock pendingLock(String message, String requestedBy) {
        return DeviceLock.builder()
                .requestId(UUID.randomUUID().toString())
                .state(DeviceLockState.LOCK_PENDING)
                .message(message)
                .requestedBy(requestedBy)
                .requestedAt(Instant.now())
                .build();
    }

    private MachineWriteResult startLock(String machineId, DeviceLock lock) {
        Instant stillInFlightSince = lock.getRequestedAt().minus(FLEET_ANSWER_WINDOW);
        return deviceLockRecorder.recordRequested(machineId, lock, stillInFlightSince);
    }

    private void requestLock(FleetMdmClient fleet, long hostId, Machine locking, DeviceLock previousLock) {
        DeviceLock lock = locking.getLock();
        String message = lock.getMessage();
        try {
            fleet.lockHost(hostId, message);
        } catch (FleetMdmApiException failure) {
            if (isRefusal(failure)) {
                takeBackLock(locking, previousLock, failure);
            }
            throw failure;
        }
    }

    private void takeBackLock(Machine locking, DeviceLock previousLock, FleetMdmApiException refusal) {
        String machineId = locking.getMachineId();
        DeviceLock lock = locking.getLock();
        String requestId = lock.getRequestId();
        try {
            deviceLockRecorder.takeBack(machineId, requestId, previousLock);
        } catch (RuntimeException takeBackFailure) {
            log.error("Failed to take back the refused lock of machineId={}", machineId, takeBackFailure);
            refusal.addSuppressed(takeBackFailure);
        }
    }
}
