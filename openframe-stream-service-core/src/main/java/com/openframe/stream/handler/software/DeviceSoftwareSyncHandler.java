package com.openframe.stream.handler.software;

import com.openframe.data.model.enums.Destination;
import com.openframe.data.model.enums.EventHandlerType;
import com.openframe.stream.handler.MessageHandler;
import com.openframe.stream.mapping.FleetRowEventMapper;
import com.openframe.stream.model.fleet.FleetHostSoftwareRow;
import com.openframe.stream.model.fleet.FleetRowEvent;
import com.openframe.stream.model.fleet.FleetSoftwareTable;
import com.openframe.stream.model.fleet.FleetSoftwareTitle;
import com.openframe.stream.model.fleet.FleetSoftwareVersion;
import com.openframe.stream.model.fleet.FleetWindowsDetailsRow;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import com.openframe.stream.service.software.DeviceSoftwareService;
import com.openframe.stream.service.software.FleetSoftwareCatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceSoftwareSyncHandler implements MessageHandler<DeserializedDebeziumMessage, IntegratedToolEnrichedData> {

    private final FleetRowEventMapper eventMapper;
    private final DeviceSoftwareService deviceSoftwareService;
    private final FleetSoftwareCatalogService fleetSoftwareCatalogService;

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
            case SOFTWARE -> syncSoftware(message);
            case SOFTWARE_TITLES -> syncSoftwareTitle(message);
        }
    }

    private void syncHostSoftware(DeserializedDebeziumMessage message) {
        FleetRowEvent<FleetHostSoftwareRow> event = eventMapper.toEvent(message, FleetHostSoftwareRow.class);
        deviceSoftwareService.syncHostSoftware(event);
    }

    private void syncWindowsDetails(DeserializedDebeziumMessage message) {
        FleetRowEvent<FleetWindowsDetailsRow> event = eventMapper.toEvent(message, FleetWindowsDetailsRow.class);
        deviceSoftwareService.syncWindowsDetails(event);
    }

    private void syncSoftware(DeserializedDebeziumMessage message) {
        FleetRowEvent<FleetSoftwareVersion> event = eventMapper.toEvent(message, FleetSoftwareVersion.class);
        fleetSoftwareCatalogService.syncSoftware(event);
    }

    private void syncSoftwareTitle(DeserializedDebeziumMessage message) {
        FleetRowEvent<FleetSoftwareTitle> event = eventMapper.toEvent(message, FleetSoftwareTitle.class);
        fleetSoftwareCatalogService.syncSoftwareTitle(event);
    }
}
