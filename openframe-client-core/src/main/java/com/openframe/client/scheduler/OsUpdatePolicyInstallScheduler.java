package com.openframe.client.scheduler;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.metrics.OsUpdateJob;
import com.openframe.client.service.rmm.osupdate.OsUpdatePolicyInstallService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

// WARNING: the interval is how late an install window can be caught: a window shorter than it may be missed.
@Component
@ConditionalOnProperty(name = {"openframe.rmm.os-update.enabled", "spring.cloud.stream.enabled"}, havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class OsUpdatePolicyInstallScheduler {

    private final OsUpdatePolicyInstallService osUpdatePolicyInstallService;
    private final OsUpdateInstallMetrics osUpdateInstallMetrics;

    @Scheduled(fixedDelayString = "${openframe.rmm.os-update.auto-update.interval:PT15M}",
            initialDelayString = "${openframe.rmm.os-update.auto-update.initial-delay:PT2M}")
    @SchedulerLock(name = "osUpdateAutoUpdate",
            lockAtMostFor = "${openframe.rmm.os-update.auto-update.lock-at-most-for:10m}",
            lockAtLeastFor = "${openframe.rmm.os-update.auto-update.lock-at-least-for:1m}")
    public void run() {
        try {
            Instant now = Instant.now();
            int sentCount = osUpdateInstallMetrics.timeJob(
                    OsUpdateJob.AUTO_UPDATE, () -> osUpdatePolicyInstallService.sendDueInstalls(now));
            if (sentCount > 0) {
                log.info("OS update auto-update sent commands to {} devices", sentCount);
            }
        } catch (Exception e) {
            log.error("OS update auto-update failed", e);
        }
    }
}
