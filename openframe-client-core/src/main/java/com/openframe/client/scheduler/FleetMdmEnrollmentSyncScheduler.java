package com.openframe.client.scheduler;

import com.openframe.client.service.mdm.FleetMdmEnrollmentSyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "openframe.fleet.mdm-enrollment.sync.enabled", havingValue = "true")
public class FleetMdmEnrollmentSyncScheduler {

    private final FleetMdmEnrollmentSyncService syncService;

    @Scheduled(cron = "${openframe.fleet.mdm-enrollment.sync.cron}", zone = "UTC")
    @SchedulerLock(name = "fleetMdmEnrollmentSync",
            lockAtMostFor = "${openframe.fleet.mdm-enrollment.sync.lock-at-most-for}",
            lockAtLeastFor = "${openframe.fleet.mdm-enrollment.sync.lock-at-least-for}")
    public void run() {
        try {
            syncService.sync();
        } catch (Exception e) {
            log.error("Fleet MDM enrollment sync failed", e);
        }
    }
}
