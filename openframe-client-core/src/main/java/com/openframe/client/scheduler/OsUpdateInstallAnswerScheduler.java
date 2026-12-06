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
public class OsUpdateInstallAnswerScheduler {

    private final OsUpdateOnDeviceService osUpdateOnDeviceService;

    @Scheduled(fixedDelayString = "${openframe.rmm.os-update.install.answer-sweep.interval:PT5M}",
            initialDelayString = "${openframe.rmm.os-update.install.answer-sweep.initial-delay:PT2M}")
    @SchedulerLock(name = "osUpdateInstallAnswerSweep",
            lockAtMostFor = "${openframe.rmm.os-update.install.answer-sweep.lock-at-most-for:15m}",
            lockAtLeastFor = "${openframe.rmm.os-update.install.answer-sweep.lock-at-least-for:1m}")
    public void run() {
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
