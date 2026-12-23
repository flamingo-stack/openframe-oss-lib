package com.openframe.stream.handler.software;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.openframe.data.model.enums.Destination;
import com.openframe.data.model.enums.EventHandlerType;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.handler.MessageHandler;
import com.openframe.stream.handler.software.FleetHostResolver.FleetHostRef;
import com.openframe.stream.model.fleet.HostSoftwareChange;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import com.openframe.stream.model.fleet.debezium.IntegratedToolEnrichedData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.openframe.stream.handler.software.FleetRowFields.differsOnlyIn;
import static com.openframe.stream.handler.software.FleetRowFields.isDelete;
import static com.openframe.stream.handler.software.FleetRowFields.isSnapshotRead;
import static com.openframe.stream.handler.software.FleetRowFields.isUpdate;
import static com.openframe.stream.handler.software.FleetRowFields.longOrNull;

@Component
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class DeviceSoftwareSyncHandler implements MessageHandler<DeserializedDebeziumMessage, IntegratedToolEnrichedData> {

    private static final String HOST_ID_COLUMN = "host_id";
    private static final Set<String> UNTRACKED_COLUMNS = Set.of("last_opened_at", "updated_at");
    private static final String SNAPSHOT_COMMIT = "snapshot";
    private static final Duration HANDLED_CHANGE_WINDOW = Duration.ofHours(24);
    private static final long HANDLED_CHANGE_CAPACITY = 100_000;

    private final FleetHostResolver fleetHostResolver;
    private final MachineFleetMembership machineFleetMembership;
    private final DeviceSoftwareSaver deviceSoftwareSaver;

    private final Cache<HostSoftwareChange, Boolean> handledChanges = Caffeine.newBuilder()
            .expireAfterWrite(HANDLED_CHANGE_WINDOW)
            .maximumSize(HANDLED_CHANGE_CAPACITY)
            .build();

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
        DebeziumMessage.Payload<JsonNode> payload = message.getPayload();
        if (payload == null || hasOnlyUntrackedChanges(payload)) {
            return;
        }
        changeOf(payload)
                .filter(change -> !isHandled(change))
                .ifPresent(this::saveHostSoftware);
    }

    private void saveHostSoftware(HostSoftwareChange change) {
        String fleetHostId = String.valueOf(change.getHostId());
        if (!fleetHostResolver.isResolvable(fleetHostId)) {
            log.debug("[software-cdc] Fleet host {} is not connected to a machine, skipping", fleetHostId);
            return;
        }
        FleetHostRef host = fleetHostResolver.resolve(fleetHostId);
        if (machineFleetMembership.isInFleet(host)) {
            deviceSoftwareSaver.save(host, change);
        } else {
            log.debug("[software-cdc] machine {} of Fleet host {} is out of the fleet, skipping",
                    host.machineId(), fleetHostId);
        }
        handledChanges.put(change, Boolean.TRUE);
    }

    private boolean isHandled(HostSoftwareChange change) {
        return handledChanges.getIfPresent(change) != null;
    }

    private static Optional<HostSoftwareChange> changeOf(DebeziumMessage.Payload<JsonNode> payload) {
        String commit = commitOf(payload);
        JsonNode changedRow = isDelete(payload.getOperation()) ? payload.getBefore() : payload.getAfter();
        return Optional.ofNullable(changedRow)
                .map(row -> longOrNull(row, HOST_ID_COLUMN))
                .map(hostId -> new HostSoftwareChange(hostId, commit));
    }

    private static String commitOf(DebeziumMessage.Payload<JsonNode> payload) {
        if (isSnapshotRead(payload.getOperation())) {
            return SNAPSHOT_COMMIT;
        }
        Optional<DebeziumMessage.Payload.Source> source = Optional.ofNullable(payload.getSource());
        Optional<String> transactionId = source.map(DebeziumMessage.Payload.Source::getGtid)
                .filter(StringUtils::isNotBlank);
        Optional<Long> committedAt = source.map(DebeziumMessage.Payload.Source::getTimestamp)
                .or(() -> Optional.ofNullable(payload.getTimestamp()));
        return transactionId
                .or(() -> committedAt.map(String::valueOf))
                .orElseGet(DeviceSoftwareSyncHandler::uniqueCommit);
    }

    private static String uniqueCommit() {
        return UUID.randomUUID().toString();
    }

    private static boolean hasOnlyUntrackedChanges(DebeziumMessage.Payload<JsonNode> payload) {
        return isUpdate(payload.getOperation())
                && differsOnlyIn(payload.getBefore(), payload.getAfter(), UNTRACKED_COLUMNS);
    }
}
