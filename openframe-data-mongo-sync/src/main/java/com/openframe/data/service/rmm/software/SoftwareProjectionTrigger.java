package com.openframe.data.service.rmm.software;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.Timer;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import static java.util.stream.Gatherers.windowFixed;

@Component
public class SoftwareProjectionTrigger {

    static final String TIMER = "openframe.software.projection";
    static final String DEVICES = "openframe.software.projection.devices";

    private static final int BATCH_SIZE = 50;
    private static final String TAG_KIND = "kind";
    private static final String KIND_TITLE = "title";
    private static final String KIND_CVE = "cve";
    private static final String TAG_OUTCOME = "outcome";
    private static final String OUTCOME_SUCCESS = "success";
    private static final String OUTCOME_ERROR = "error";

    private final SoftwareProjector softwareProjector;
    private final VulnerabilityProjector vulnerabilityProjector;
    private final MeterRegistry meterRegistry;

    public SoftwareProjectionTrigger(SoftwareProjector softwareProjector,
                                     VulnerabilityProjector vulnerabilityProjector,
                                     ObjectProvider<MeterRegistry> meterRegistry) {
        this.softwareProjector = softwareProjector;
        this.vulnerabilityProjector = vulnerabilityProjector;
        this.meterRegistry = meterRegistry.getIfAvailable(() -> Metrics.globalRegistry);
    }

    public void titlesChanged(String tenantId, Collection<Long> softwareTitleIds) {
        if (tenantId == null || softwareTitleIds.isEmpty()) {
            return;
        }
        softwareTitleIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .gather(windowFixed(BATCH_SIZE))
                .forEach(batch -> project(KIND_TITLE, () -> softwareProjector.projectBatch(tenantId, batch)));
    }

    public void cvesChanged(String tenantId, Collection<String> cveIds) {
        if (tenantId == null || cveIds.isEmpty()) {
            return;
        }
        cveIds.stream()
                .filter(StringUtils::isNotBlank)
                .distinct()
                .gather(windowFixed(BATCH_SIZE))
                .forEach(batch -> project(KIND_CVE, () -> vulnerabilityProjector.projectBatch(tenantId, batch)));
    }

    private void project(String kind, Supplier<List<Integer>> projection) {
        Timer.Sample sample = Timer.start(meterRegistry);
        String outcome = OUTCOME_ERROR;
        try {
            recordDevices(kind, projection.get());
            outcome = OUTCOME_SUCCESS;
        } finally {
            Timer timer = meterRegistry.timer(TIMER, TAG_KIND, kind, TAG_OUTCOME, outcome);
            sample.stop(timer);
        }
    }

    private void recordDevices(String kind, List<Integer> devices) {
        DistributionSummary summary = meterRegistry.summary(DEVICES, TAG_KIND, kind);
        devices.forEach(summary::record);
    }
}
