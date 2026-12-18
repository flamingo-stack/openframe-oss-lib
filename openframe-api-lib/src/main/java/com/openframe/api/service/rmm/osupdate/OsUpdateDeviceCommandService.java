package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.service.device.DeviceService;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsRebootPending;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.nats.delivery.OsUpdateRestartDeliverySeed;
import com.openframe.data.nats.delivery.OsUpdateScanDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.delivery.route.DeviceCommandSender;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMode;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.spec.DeliverySeed;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_RESTART;
import static com.openframe.data.document.audit.AuditAction.OS_UPDATE_SCAN;

// A technician's Scan Now and Restart Now on one Windows device.
@Slf4j
@Service
@ConditionalOnProperty(name = {"openframe.rmm.os-update.enabled", "spring.cloud.stream.enabled"}, havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateDeviceCommandService {

    // WARNING: the agent drops a Restart Now it gets later: a restart hours after the click would surprise the user.
    private static final Duration RESTART_NOW_VALID_FOR = Duration.ofMinutes(15);

    private final DeviceService deviceService;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    private final DeliveryRouter deliveryRouter;
    private final TenantIdProvider tenantIdProvider;

    @Audited(action = OS_UPDATE_SCAN, targetId = "#machineId", compare = false)
    public boolean scanOsUpdates(String machineId) {
        findWindowsDeviceOsState(machineId);
        String requestId = UUID.randomUUID().toString();
        OsUpdateScanDeliverySeed osUpdateScanDeliverySeed = new OsUpdateScanDeliverySeed(machineId, requestId);
        send(osUpdateScanDeliverySeed);
        log.info("Sent OS update scan requestId={} machineId={}", requestId, machineId);
        return true;
    }

    @Audited(action = OS_UPDATE_RESTART, targetId = "#machineId", compare = false)
    public boolean restartDevice(String machineId) {
        verifyRestartPending(machineId);
        List<String> machineIds = List.of(machineId);
        if (deviceService.countOnlineDevices(machineIds) == 0) {
            throw new BadRequestException("The device is offline: " + machineId);
        }
        String requestId = UUID.randomUUID().toString();
        // WARNING: never held for an offline device: a restart that arrives hours later would surprise its user.
        OsUpdateRestartDeliverySeed osUpdateRestartDeliverySeed = OsUpdateRestartDeliverySeed.builder()
                .machineId(machineId)
                .requestId(requestId)
                .mode(OsUpdateRestartMode.FORCE)
                .offlineBehavior(DeliveryOfflineBehavior.SKIP)
                .validUntil(Instant.now().plus(RESTART_NOW_VALID_FOR))
                .build();
        send(osUpdateRestartDeliverySeed);
        log.info("Sent OS update restart requestId={} machineId={}", requestId, machineId);
        return true;
    }

    // Restart Now only finishes the updates Windows waits on: a device that waits for no restart is refused, and so
    // is one whose agent cannot install OS updates.
    // WARNING: rebootPending changes only with the hourly OS report: right after an install only the restart prompt
    // or an update waiting for the restart tells it.
    public void verifyRestartPending(String machineId) {
        DeviceOsState deviceOsState = findWindowsDeviceOsState(machineId);
        if (!deviceOsState.isOsUpdateInstallable()) {
            throw new BadRequestException("The agent of the device cannot install OS updates, update the agent: "
                    + machineId);
        }
        boolean restartPending = deviceOsState.getRebootPending() == OsRebootPending.YES
                || deviceOsState.getRestartPrompt() != null
                || hasUpdateWaitingForRestart(machineId);
        if (!restartPending) {
            throw new BadRequestException("Windows waits for no restart on the device: " + machineId);
        }
    }

    private boolean hasUpdateWaitingForRestart(String machineId) {
        List<OsUpdateOnDeviceStatus> restartPending = List.of(OsUpdateOnDeviceStatus.RESTART_PENDING);
        return !osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(machineId, restartPending).isEmpty();
    }

    private DeviceOsState findWindowsDeviceOsState(String machineId) {
        deviceService.verifyDispatchable(machineId);
        String tenantId = tenantIdProvider.getTenantId();
        Optional<DeviceOsState> deviceOsState = deviceOsStateRepository.findByTenantIdAndMachineId(tenantId, machineId);
        return deviceOsState
                .filter(windowsDeviceOsState -> windowsDeviceOsState.getPlatform() == OsPlatform.WINDOWS)
                .orElseThrow(() -> new BadRequestException("The device sent no Windows OS report: " + machineId));
    }

    private void send(DeliverySeed deliverySeed) {
        if (!deliveryRouter.dispatch(deliverySeed)) {
            throw new ConflictException(DeviceCommandSender.UNREACHABLE);
        }
    }
}
