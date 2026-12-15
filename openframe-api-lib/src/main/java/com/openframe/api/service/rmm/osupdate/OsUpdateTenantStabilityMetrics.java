package com.openframe.api.service.rmm.osupdate;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

// The tenant summary of stability is computed on read over every device of a page's updates: these show its cost.
// Tenant ids are never tags: every tenant's api service is its own scrape target.
@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateTenantStabilityMetrics {

    private static final String DURATION_TIMER = "openframe.rmm.os_update.tenant_stability.duration";
    private static final String RECORDS_SUMMARY = "openframe.rmm.os_update.tenant_stability.records";

    private final MeterRegistry meterRegistry;

    public Timer.Sample start() {
        return Timer.start(meterRegistry);
    }

    public void recordComputed(Timer.Sample started, int loadedRecords) {
        started.stop(meterRegistry.timer(DURATION_TIMER));
        meterRegistry.summary(RECORDS_SUMMARY).record(loadedRecords);
    }
}
