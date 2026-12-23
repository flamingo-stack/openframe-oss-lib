package com.openframe.stream.handler.software.mirror;

import com.openframe.data.repository.fleet.software.FleetSoftwareMirrorRepository;
import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Copies Fleet's software tables into Mongo from their CDC events. A batch becomes one bulk write per table: no Fleet
 * call, no lookup and no counters. Tables arrive on separate topics, so a row can be here before the row it points to;
 * readers have to allow for that.
 *
 * <p>Every write is an upsert or a delete by the Fleet key, so a redelivered batch is harmless. A failed write is
 * thrown for Kafka to redeliver; an event that can never be read is logged and skipped.
 */
@Component
@ConditionalOnProperty(name = FleetSoftwareMirrorWriter.ENABLED_PROPERTY, havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class FleetSoftwareMirrorWriter {

    public static final String ENABLED_PROPERTY = "openframe.fleet.software-mirror.enabled";

    private final FleetSoftwareMirrorRepository repository;

    public void write(List<CommonDebeziumMessage> messages) {
        Map<String, TableChanges<?>> changesByTable = new LinkedHashMap<>();
        MirroredTable.ALL.forEach(table -> changesByTable.put(table.name(), new TableChanges<>(table)));
        messages.forEach(message -> collect(message, changesByTable));
        changesByTable.values().forEach(this::store);
        deleteDetailsOfDeletedSoftware(changesByTable);
    }

    private void collect(CommonDebeziumMessage message, Map<String, TableChanges<?>> changesByTable) {
        DebeziumMessage.Payload<JsonNode> payload = message == null ? null : message.getPayload();
        DebeziumMessage.Payload.Source source = payload == null ? null : payload.getSource();
        String table = source == null ? null : source.getTable();
        TableChanges<?> changes = changesByTable.get(table);
        if (changes == null) {
            log.warn("[software-mirror] event of table {} is not mirrored, skipping", table);
            return;
        }
        try {
            apply(payload, changes);
        } catch (MalformedFleetRowException e) {
            log.warn("[software-mirror] unreadable {} event at {}:{}, skipping: {}",
                    table, source.getBinlogFile(), source.getBinlogPosition(), e.getMessage());
        }
    }

    private static void apply(DebeziumMessage.Payload<JsonNode> payload, TableChanges<?> changes) {
        String operation = payload.getOperation();
        switch (operation) {
            case "c", "u", "r" -> changes.save(rowOf(payload.getAfter()));
            case "d" -> changes.delete(rowOf(payload.getBefore()));
            case null, default -> throw new MalformedFleetRowException("Unsupported operation " + operation);
        }
    }

    private static FleetRow rowOf(JsonNode columns) {
        if (columns == null || !columns.isObject()) {
            throw new MalformedFleetRowException("No row");
        }
        return new FleetRow(columns);
    }

    private <T> void store(TableChanges<T> changes) {
        repository.write(changes.document(), changes.saved(), changes.deleted());
    }

    // MySQL removes these rows by ON DELETE CASCADE, which the binlog and so Debezium never see. Runs after the
    // batch's own details are stored; a software id is never reused, so no later row can be lost.
    private void deleteDetailsOfDeletedSoftware(Map<String, TableChanges<?>> changesByTable) {
        TableChanges<?> software = changesByTable.get(MirroredTable.SOFTWARE.name());
        List<Long> softwareIds = software.deleted().stream().map(Long.class::cast).toList();
        if (!softwareIds.isEmpty()) {
            repository.deleteWindowsDetailsOf(softwareIds);
        }
    }
}
