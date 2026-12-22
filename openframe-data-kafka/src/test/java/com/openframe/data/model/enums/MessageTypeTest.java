package com.openframe.data.model.enums;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MessageTypeTest {

    @ParameterizedTest
    @EnumSource(value = MessageType.class, mode = EnumSource.Mode.EXCLUDE, names = "ACCESS_CHANGE_EVENT")
    void getDestinationList_eventLoggedTypes_saveDetailsBeforePublishingToTheList(MessageType type) {
        List<String> destinations = type.getDestinationList().stream().map(Destination::name).toList();
        if (destinations.contains("KAFKA_PINOT")) {
            assertThat(destinations).startsWith("LOKI_EVENT_LOG", "KAFKA_PINOT");
        }
    }

    @Test
    void remoteSessionAuditEvent_routesAsAMeshCentralEventToTheEventLogAndPinot() {
        // setup
        MessageType type = MessageType.REMOTE_SESSION_AUDIT_EVENT;

        // execution
        IntegratedToolType toolType = type.getIntegratedToolType();

        // verifications
        assertThat(toolType).isEqualTo(IntegratedToolType.MESHCENTRAL);
        assertThat(type.getDataEnrichmentServiceType()).isEqualTo(DataEnrichmentServiceType.INTEGRATED_TOOLS_EVENTS);
        assertThat(type.getDestinationList())
                .containsExactly(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT);
        assertThat(type.getEventHandlerType()).isEqualTo(EventHandlerType.COMMON_TYPE);
    }

    @Test
    void accessChangeEvent_preEnrichedOpenframeToLokiThenPinot() {
        // setup
        MessageType type = MessageType.ACCESS_CHANGE_EVENT;

        // execution
        IntegratedToolType toolType = type.getIntegratedToolType();

        // verifications
        assertThat(toolType).isEqualTo(IntegratedToolType.OPENFRAME);
        assertThat(type.getDataEnrichmentServiceType()).isEqualTo(DataEnrichmentServiceType.PRE_ENRICHED);
        assertThat(type.getDestinationList())
                .containsExactly(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT);
        assertThat(type.getEventHandlerType()).isEqualTo(EventHandlerType.COMMON_TYPE);
    }

    @Test
    void openframeToolType_dbNameOpenframe() {
        // execution
        String dbName = IntegratedToolType.OPENFRAME.getDbName();

        // verifications
        assertThat(dbName).isEqualTo("openframe");
    }

    @Test
    void meshCentralEvent_routesToTheEventLogsPinotTheTenantRemoteSessionEventAndTheAudit() {
        // setup
        MessageType type = MessageType.MESHCENTRAL_EVENT;

        // execution
        List<Destination> destinations = type.getDestinationList();

        // verifications
        assertThat(destinations).containsExactly(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT,
                Destination.TENANT_REMOTE_SESSION_EVENT, Destination.KAFKA_AUDIT);
        assertThat(type.getEventHandlerType()).isEqualTo(EventHandlerType.COMMON_TYPE);
    }

    @Test
    void fleetMdmEvent_routesToTheEventLogsPinotTheDeviceMdmResultsAndTheAudit() {
        // setup
        MessageType type = MessageType.FLEET_MDM_EVENT;

        // execution
        List<Destination> destinations = type.getDestinationList();

        // verifications
        assertThat(destinations).containsExactly(Destination.LOKI_EVENT_LOG, Destination.KAFKA_PINOT,
                Destination.MONGO_DEVICE_MDM_RESULTS, Destination.KAFKA_AUDIT);
    }
}
