package com.openframe.stream.handler.software;

import com.openframe.data.model.enums.Destination;
import com.openframe.data.model.enums.EventHandlerType;
import com.openframe.stream.handler.MessageHandler;
import com.openframe.stream.mapping.FleetRowEventMapper;
import com.openframe.stream.model.fleet.FleetHostSoftwareInstalledPathRow;
import com.openframe.stream.model.fleet.FleetHostSoftwareRow;
import com.openframe.stream.model.fleet.FleetRowEvent;
import com.openframe.stream.model.fleet.FleetSoftwareTable;
import com.openframe.stream.model.fleet.FleetSoftwareTitleRow;
import com.openframe.stream.model.fleet.FleetSoftwareRow;
import com.openframe.stream.model.fleet.FleetWindowsDetailsRow;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import com.openframe.stream.service.software.FleetSoftwareService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
public class FleetSoftwareSyncHandler implements MessageHandler<DeserializedDebeziumMessage, IntegratedToolEnrichedData> {

    private final FleetRowEventMapper eventMapper;
    private final FleetSoftwareService fleetSoftwareService;

    @Override
    public EventHandlerType getType() {
        return EventHandlerType.COMMON_TYPE;
    }

    @Override
    public Destination getDestination() {
        return Destination.MONGO_DEVICE_SOFTWARE;
    }

    @Override
    public void handle(DeserializedDebeziumMessage message, IntegratedToolEnrichedData extraParams) {
        FleetSoftwareTable table = eventMapper.tableOf(message);
        switch (table) {
            case HOST_SOFTWARE -> syncHostSoftware(message);
            case HOST_SOFTWARE_WINDOWS_DETAILS -> syncWindowsDetails(message);
            case HOST_SOFTWARE_INSTALLED_PATHS -> syncInstalledPath(message);
            case SOFTWARE -> syncSoftware(message);
            case SOFTWARE_TITLES -> syncSoftwareTitle(message);
        }
    }

    private void syncHostSoftware(DeserializedDebeziumMessage message) {
        FleetRowEvent<FleetHostSoftwareRow> event = eventMapper.toEvent(message, FleetHostSoftwareRow.class);
        fleetSoftwareService.syncHostSoftware(event);
    }

    private void syncWindowsDetails(DeserializedDebeziumMessage message) {
        FleetRowEvent<FleetWindowsDetailsRow> event = eventMapper.toEvent(message, FleetWindowsDetailsRow.class);
        fleetSoftwareService.syncWindowsDetails(event);
    }

    private void syncInstalledPath(DeserializedDebeziumMessage message) {
        FleetRowEvent<FleetHostSoftwareInstalledPathRow> event = eventMapper.toEvent(message, FleetHostSoftwareInstalledPathRow.class);
        fleetSoftwareService.syncInstalledPath(event);
    }

    private void syncSoftware(DeserializedDebeziumMessage message) {
        FleetRowEvent<FleetSoftwareRow> event = eventMapper.toEvent(message, FleetSoftwareRow.class);
        fleetSoftwareService.syncSoftware(event);
    }

    private void syncSoftwareTitle(DeserializedDebeziumMessage message) {
        FleetRowEvent<FleetSoftwareTitleRow> event = eventMapper.toEvent(message, FleetSoftwareTitleRow.class);
        fleetSoftwareService.syncSoftwareTitle(event);
    }
}
