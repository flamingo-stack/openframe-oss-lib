package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.service.device.DeviceService;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.nats.delivery.OsUpdateRestartDeliverySeed;
import com.openframe.data.nats.delivery.OsUpdateScanDeliverySeed;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.delivery.route.DeviceCommandSender;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMode;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.spec.DeliverySeed;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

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

    private final DeviceService deviceService;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final DeliveryRouter deliveryRouter;
    private final TenantIdProvider tenantIdProvider;

    @Audited(action = OS_UPDATE_SCAN, targetId = "#machineId")
    public boolean scanOsUpdates(String machineId) {
        verifyWindowsDevice(machineId);
        String requestId = UUID.randomUUID().toString();
        OsUpdateScanDeliverySeed osUpdateScanDeliverySeed = new OsUpdateScanDeliverySeed(machineId, requestId);
        send(osUpdateScanDeliverySeed);
        log.info("Sent OS update scan requestId={} machineId={}", requestId, machineId);
        return true;
    }

    @Audited(action = OS_UPDATE_RESTART, targetId = "#machineId")
    public boolean restartDevice(String machineId) {
        verifyWindowsDevice(machineId);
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
                .build();
        send(osUpdateRestartDeliverySeed);
        log.info("Sent OS update restart requestId={} machineId={}", requestId, machineId);
        return true;
    }

    private void verifyWindowsDevice(String machineId) {
        deviceService.verifyDispatchable(machineId);
        String tenantId = tenantIdProvider.getTenantId();
        Optional<DeviceOsState> deviceOsState = deviceOsStateRepository.findByTenantIdAndMachineId(tenantId, machineId);
        boolean windows = deviceOsState
                .map(DeviceOsState::getPlatform)
                .filter(OsPlatform.WINDOWS::equals)
                .isPresent();
        if (!windows) {
            throw new BadRequestException("The device sent no Windows OS report: " + machineId);
        }
    }

    private void send(DeliverySeed deliverySeed) {
        if (!deliveryRouter.dispatch(deliverySeed)) {
            throw new ConflictException(DeviceCommandSender.UNREACHABLE);
        }
    }
}
