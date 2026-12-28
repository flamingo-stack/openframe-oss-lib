package com.openframe.api.service;

import com.openframe.api.dto.audit.LogDetails;
import com.openframe.api.mapper.LogDetailsMapper;
import com.openframe.data.loki.toolevent.LokiLogEventRepository;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

@Service
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "openframe.tool-events.store", havingValue = "loki")
public class LokiLogDetailsService implements LogDetailsService {

    private final LokiLogEventRepository lokiLogEventRepository;
    private final TenantIdProvider tenantIdProvider;
    private final LogDetailsMapper logDetailsMapper;
    private final MachineRepository machineRepository;

    @Override
    public Optional<LogDetails> findLogDetails(String ingestDay, String toolType, String eventType, Instant timestamp,
                                               String toolEventId) {
        log.debug("Finding log details for toolType: {}, timestamp: {}, toolEventId: {}",
                toolType, timestamp, toolEventId);

        String tenantId = tenantIdProvider.getTenantId();
        Optional<LogDetails> details = lokiLogEventRepository
                .find(tenantId, toolType, timestamp, toolEventId)
                .map(logDetailsMapper::toLogDetails)
                .filter(this::inCallersCustomers);
        if (details.isPresent()) {
            log.debug("Log details found");
        } else {
            log.warn("Tool event not found in Loki: tenantId={}, toolType={}, timestamp={}, toolEventId={}",
                    tenantId, toolType, timestamp, toolEventId);
        }
        return details;
    }

    /**
     * Whether a caller limited to some customers may open the event, as the log list decides: by the customer stamped
     * on the event, or, for an event without one, by whether the caller can see its device. Always true for a caller
     * with every customer.
     */
    private boolean inCallersCustomers(LogDetails details) {
        return CallerCustomers.restriction()
                .map(customers -> inCustomers(details, customers))
                .orElse(true);
    }

    private boolean inCustomers(LogDetails details, Set<String> customers) {
        if (details.getOrganizationId() != null) {
            return customers.contains(details.getOrganizationId());
        }
        return details.getDeviceId() != null && machineRepository.findByMachineId(details.getDeviceId()).isPresent();
    }
}
