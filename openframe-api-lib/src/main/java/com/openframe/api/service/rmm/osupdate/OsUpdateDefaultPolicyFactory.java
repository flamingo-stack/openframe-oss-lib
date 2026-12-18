package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdateDefaultPolicyFactory {

    private static final String WORKSTATIONS_NAME = "Workstations";
    private static final String SERVERS_NAME = "Servers";
    private static final long WORKSTATIONS_RESTART_DEADLINE_SECONDS = 604_800;
    private static final int WORKSTATIONS_RESTART_COUNTDOWN_SECONDS = 300;

    // The policy "Turn On for All" makes for devices no policy fits: of their product type, for every
    // organization. Not stored: no id, tenant or dates.
    // Workstations restart within 7 days with a 5-minute countdown; servers restart when their user does.
    public OsUpdatePolicy create(OsProductType osProductType, OsUpdateIncidentSettings incidentDefaults) {
        if (osProductType == OsProductType.SERVER) {
            return OsUpdatePolicy.builder()
                    .name(SERVERS_NAME)
                    .enabled(true)
                    .osProductType(osProductType)
                    .incidentSettings(incidentDefaults)
                    .build();
        }
        return OsUpdatePolicy.builder()
                .name(WORKSTATIONS_NAME)
                .enabled(true)
                .restartDeadlineSeconds(WORKSTATIONS_RESTART_DEADLINE_SECONDS)
                .restartCountdownSeconds(WORKSTATIONS_RESTART_COUNTDOWN_SECONDS)
                .osProductType(osProductType)
                .incidentSettings(incidentDefaults)
                .build();
    }
}
