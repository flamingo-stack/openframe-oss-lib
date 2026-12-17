package com.openframe.client.scheduler;

import com.openframe.client.service.rmm.osupdate.OsUpdateOnDeviceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class OsUpdateInstallScheduler {

    private final OsUpdateOnDeviceService osUpdateOnDeviceService;

    @Scheduled(fixedDelayString = "${openframe.rmm.os-update.install.sweep.interval:PT1M}",
            initialDelayString = "${openframe.rmm.os-update.install.sweep.initial-delay:PT1M}")
    @SchedulerLock(name = "osUpdateInstallSweep",
            lockAtMostFor = "${openframe.rmm.os-update.install.sweep.lock-at-most-for:5m}",
            lockAtLeastFor = "${openframe.rmm.os-update.install.sweep.lock-at-least-for:30s}")
    public void run() {
        closeSentInstallCommands();
        closeUnansweredInstalls();
    }

    private void closeSentInstallCommands() {
        try {
            int closedCount = osUpdateOnDeviceService.closeSentInstallCommands();
            if (closedCount > 0) {
                log.info("Closed {} OS update install commands by their delivery", closedCount);
            }
        } catch (Exception e) {
            log.error("OS update install command sweep failed", e);
        }
    }

    private void closeUnansweredInstalls() {
        try {
            int closedCount = osUpdateOnDeviceService.closeUnansweredInstalls();
            if (closedCount > 0) {
                log.info("Closed {} OS update installs with no answer of the device", closedCount);
            }
        } catch (Exception e) {
            log.error("OS update install answer sweep failed", e);
        }
    }
}
