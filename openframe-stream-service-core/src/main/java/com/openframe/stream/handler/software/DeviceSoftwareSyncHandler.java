package com.openframe.stream.handler.software;

import com.openframe.data.model.enums.Destination;
import com.openframe.data.model.enums.EventHandlerType;
import com.openframe.stream.handler.MessageHandler;
import com.openframe.stream.mapping.FleetHostSoftwareEventMapper;
import com.openframe.stream.model.fleet.FleetHostSoftwareEvent;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import com.openframe.stream.service.software.DeviceSoftwareService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceSoftwareSyncHandler implements MessageHandler<DeserializedDebeziumMessage, IntegratedToolEnrichedData> {

    private final FleetHostSoftwareEventMapper eventMapper;
    private final DeviceSoftwareService deviceSoftwareService;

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
        FleetHostSoftwareEvent event = eventMapper.toEvent(message);
        deviceSoftwareService.syncHostSoftware(event);
    }
}
