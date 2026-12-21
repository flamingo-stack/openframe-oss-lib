package com.openframe.management.scheduler;

import com.openframe.data.document.tool.IntegratedToolId;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.management.service.FleetHostDeletionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "openframe.fleet-mdm.host-deletion.enabled", havingValue = "true")
public class FleetHostDeletionScheduler {

    private final IntegratedToolRepository toolRepository;
    private final FleetHostDeletionService deletionService;

    @Scheduled(fixedDelayString = "${openframe.fleet-mdm.host-deletion.interval}")
    @SchedulerLock(name = "fleetHostDeletion",
            lockAtMostFor = "${openframe.fleet-mdm.host-deletion.lock-at-most-for}")
    public void deleteDueHosts() {
        try {
            toolRepository.findByKey(IntegratedToolId.FLEET_SERVER_ID.getValue())
                    .ifPresent(deletionService::deleteDueHosts);
        } catch (Exception e) {
            log.error("Fleet host deletion failed, will retry on next tick: {}", e.getMessage(), e);
        }
    }
}
