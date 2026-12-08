package com.openframe.api.service.device;

import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.rmm.fleet.FleetHostIds;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MdmMachineRepository;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static com.openframe.api.service.device.FleetDeviceActions.isManagedWindows;
import static com.openframe.api.service.device.FleetDeviceActions.isRefusal;
import static com.openframe.data.document.audit.AuditAction.DEVICE_LOCK;
import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * Locks a managed Windows PC through Fleet. The lock state lives on {@code Machine.lock}: this service starts it as
 * {@code LOCK_PENDING} and takes it back when Fleet refuses; Fleet's results finish it through {@code DeviceLockRecorder}.
 */
@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class DeviceLockService {

    static final int MAX_MESSAGE_LENGTH = 240;

    private static final Duration FLEET_ANSWER_WINDOW = Duration.ofMinutes(1);

    private final DeviceService deviceService;
    private final FleetHostIds fleetHostIds;
    private final FleetMdmClientProvider fleetMdmClientProvider;
    private final MdmMachineRepository mdmMachineRepository;

    @Audited(action = DEVICE_LOCK, targetId = "#machineId", storeIfUnchanged = true)
    public Machine lockWindowsDevice(@NotBlank String machineId, String message, @NotBlank String requestedBy) {
        Machine machine = deviceService.findByMachineId(machineId)
                .orElseThrow(() -> new DeviceNotFoundException("Device not found: " + machineId));
        if (!isManagedWindows(machine)) {
            throw new BadRequestException("Only a managed Windows device can be locked");
        }
        String recoveryScreenMessage = recoveryScreenMessage(message);
        long hostId = fleetHostIds.findFleetHostId(machineId)
                .orElseThrow(() -> new BadRequestException("The device is not connected to Fleet"));
        FleetMdmClient fleet = fleetMdmClientProvider.client();

        DeviceLock lock = pendingLock(recoveryScreenMessage, requestedBy);
        Machine locking = startLock(machineId, lock);
        DeviceLock previousLock = locking.getLock();
        locking.setLock(lock);
        locking.setUpdatedAt(lock.getRequestedAt());
        requestLock(fleet, hostId, locking, previousLock);
        log.info("Lock requested for machineId={}, Fleet host {}", machineId, hostId);
        return locking;
    }

    private static String recoveryScreenMessage(String message) {
        if (isBlank(message)) {
            return null;
        }
        String text = message.replace("\r\n", "\n").strip();
        int textEnd = text.length();
        if (text.codePointCount(0, textEnd) > MAX_MESSAGE_LENGTH) {
            throw new BadRequestException("The message can have up to " + MAX_MESSAGE_LENGTH + " characters");
        }
        if (text.chars().anyMatch(c -> c != '\n' && Character.isISOControl(c))) {
            throw new BadRequestException("The message can't have control characters other than line breaks");
        }
        return text;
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

    private Machine startLock(String machineId, DeviceLock lock) {
        Instant stillInFlightSince = lock.getRequestedAt().minus(FLEET_ANSWER_WINDOW);
        return mdmMachineRepository.startLock(machineId, lock, stillInFlightSince)
                .orElseThrow(() -> new ConflictException("The device has changed or its lock was requested less than a minute ago"));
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
            mdmMachineRepository.takeBackLock(machineId, requestId, previousLock);
        } catch (DataAccessException takeBackFailure) {
            log.error("Failed to take back the refused lock of machineId={}", machineId, takeBackFailure);
            refusal.addSuppressed(takeBackFailure);
        }
    }
}
