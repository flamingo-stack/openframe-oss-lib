package com.openframe.data.model.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

@Getter
@AllArgsConstructor
public enum MessageType {

    MESHCENTRAL_EVENT(IntegratedToolType.MESHCENTRAL, DataEnrichmentServiceType.INTEGRATED_TOOLS_EVENTS,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT,
                    Destination.TENANT_REMOTE_SESSION_EVENT, Destination.KAFKA_AUDIT),
            EventHandlerType.COMMON_TYPE),
    COMMAND_EXECUTED(IntegratedToolType.RMM, DataEnrichmentServiceType.RMM_RESULTS,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT, Destination.MONGO_COMMAND_HISTORY), EventHandlerType.COMMON_TYPE),
    SCRIPT_EXECUTED(IntegratedToolType.RMM, DataEnrichmentServiceType.RMM_RESULTS,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT, Destination.MONGO_HISTORY), EventHandlerType.COMMON_TYPE),
    OS_UPDATE_HISTORY_EVENT(IntegratedToolType.RMM, DataEnrichmentServiceType.RMM_RESULTS,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT), EventHandlerType.COMMON_TYPE),
    FLEET_MDM_EVENT(IntegratedToolType.FLEET, DataEnrichmentServiceType.INTEGRATED_TOOLS_EVENTS,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT, Destination.MONGO_DEVICE_MDM_RESULTS,
                    Destination.KAFKA_AUDIT), EventHandlerType.COMMON_TYPE),
    FLEET_MDM_QUERY_RESULT_EVENT(IntegratedToolType.FLEET, DataEnrichmentServiceType.INTEGRATED_TOOLS_EVENTS,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT), EventHandlerType.COMMON_TYPE),
    FLEET_MDM_POLICY_ACTIVITY_EVENT(IntegratedToolType.FLEET, DataEnrichmentServiceType.INTEGRATED_TOOLS_EVENTS,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT, Destination.KAFKA_AUDIT),
            EventHandlerType.COMMON_TYPE),
    FLEET_MDM_POLICY_MEMBERSHIP_EVENT(IntegratedToolType.FLEET, DataEnrichmentServiceType.INTEGRATED_TOOLS_EVENTS,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT), EventHandlerType.COMMON_TYPE),
    MICROSOFT_365_AUDIT_EVENT(IntegratedToolType.MICROSOFT_365, DataEnrichmentServiceType.PRE_ENRICHED,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT), EventHandlerType.COMMON_TYPE),
    GOOGLE_WORKSPACE_AUDIT_EVENT(IntegratedToolType.GOOGLE_WORKSPACE, DataEnrichmentServiceType.PRE_ENRICHED,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT), EventHandlerType.COMMON_TYPE),
    REMOTE_SESSION_AUDIT_EVENT(IntegratedToolType.MESHCENTRAL, DataEnrichmentServiceType.INTEGRATED_TOOLS_EVENTS,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT), EventHandlerType.COMMON_TYPE),
    ACCESS_CHANGE_EVENT(IntegratedToolType.OPENFRAME, DataEnrichmentServiceType.PRE_ENRICHED,
            List.of(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT), EventHandlerType.COMMON_TYPE),

    FLEET_MDM_HOST_SOFTWARE_EVENT(IntegratedToolType.FLEET, DataEnrichmentServiceType.INTEGRATED_TOOLS_EVENTS,
            List.of(Destination.MONGO_DEVICE_SOFTWARE), EventHandlerType.COMMON_TYPE),
    FLEET_MDM_WINDOWS_PROFILE_STATUS_EVENT(IntegratedToolType.FLEET, DataEnrichmentServiceType.PRE_ENRICHED,
            List.of(), EventHandlerType.COMMON_TYPE),
    FLEET_MDM_HOST_MDM_STATE_EVENT(IntegratedToolType.FLEET, DataEnrichmentServiceType.PRE_ENRICHED,
            List.of(), EventHandlerType.COMMON_TYPE),
    FLEET_MDM_HOST_DISK_ENCRYPTION_EVENT(IntegratedToolType.FLEET, DataEnrichmentServiceType.PRE_ENRICHED,
            List.of(), EventHandlerType.COMMON_TYPE);

    private final IntegratedToolType integratedToolType;

    private final DataEnrichmentServiceType dataEnrichmentServiceType;

    private final List<Destination> destinationList;

    private final EventHandlerType eventHandlerType;
}
