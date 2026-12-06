package com.openframe.client.listener.rmm;

import com.openframe.client.service.rmm.osupdate.OsUpdateOnDeviceService;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.track.DeliveryDoneEvent;
import com.openframe.delivery.track.DeliveryFailedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;

// WARNING: runs inside the delivery sweep or the delivery.result listener: a failure here must not reach them.
@Slf4j
@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateInstallDeliveryListener {

    private final OsUpdateOnDeviceService osUpdateOnDeviceService;

    @EventListener
    public void onDeliveryDone(DeliveryDoneEvent event) {
        if (event.type() != DeliveryType.OS_UPDATE_INSTALL) {
            return;
        }
        String requestId = event.targetId();
        String machineId = event.machineId();
        try {
            runOverReport(() -> osUpdateOnDeviceService.startInstall(requestId, machineId));
        } catch (Exception e) {
            log.error("Could not mark the OS updates as installing requestId={} machineId={}", requestId, machineId, e);
        }
    }

    @EventListener
    public void onDeliveryFailed(DeliveryFailedEvent event) {
        if (event.type() != DeliveryType.OS_UPDATE_INSTALL) {
            return;
        }
        String requestId = event.targetId();
        String machineId = event.machineId();
        log.warn("OS update install command not delivered requestId={} machineId={} reason={}",
                requestId, machineId, event.failure());
        try {
            runOverReport(() -> osUpdateOnDeviceService.failUndelivered(requestId, machineId));
        } catch (Exception e) {
            log.error("Could not close the undelivered OS update install command requestId={} machineId={}",
                    requestId, machineId, e);
        }
    }

    // WARNING: a report of the device may rewrite the same rows at the same moment: the loser reads them again once.
    private static void runOverReport(Runnable change) {
        try {
            change.run();
        } catch (OptimisticLockingFailureException reportWonTheRows) {
            change.run();
        }
    }
}
