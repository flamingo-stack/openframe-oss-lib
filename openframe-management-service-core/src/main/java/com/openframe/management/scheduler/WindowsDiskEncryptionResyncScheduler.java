package com.openframe.management.scheduler;

import com.openframe.data.document.tool.IntegratedToolId;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.management.service.WindowsDiskEncryptionResyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "openframe.fleet-mdm.disk-encryption-resync.enabled", havingValue = "true")
public class WindowsDiskEncryptionResyncScheduler {

    private final IntegratedToolRepository toolRepository;
    private final WindowsDiskEncryptionResyncService resyncService;

    @Scheduled(fixedDelayString = "${openframe.fleet-mdm.disk-encryption-resync.interval-ms}")
    @SchedulerLock(name = "windowsDiskEncryptionResync",
            lockAtMostFor = "${openframe.fleet-mdm.disk-encryption-resync.lock-at-most-for}")
    public void resync() {
        try {
            toolRepository.findByKey(IntegratedToolId.FLEET_SERVER_ID.getValue())
                    .ifPresent(resyncService::resyncIfNeeded);
        } catch (Exception e) {
            log.error("Windows disk encryption resync failed, will retry on next tick: {}", e.getMessage(), e);
        }
    }
}
