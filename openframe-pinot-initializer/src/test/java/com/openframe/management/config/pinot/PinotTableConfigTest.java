package com.openframe.management.config.pinot;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// Erasure of a deleted tenant (CU-17tkuw62cvq) relies on compaction removing every superseded row: a threshold
// of one invalid record and IN_MEMORY valid doc ids on logs (no snapshots there). Replicas must agree on valid docs
// (Pinot 1.6+). No task cap: the single minion runs one task at a time, and a cap would shrink the nightly run.
// Only task config changes: the controller reads it, so no Pinot server restart. The upsert config must stay.
// The devices percent threshold is a property: today's 30% unless an env opts in, so Pinot 1.4.0 envs keep running as now.
class PinotTableConfigTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String COMPACTION = "UpsertCompactionTask";
    private static final String DEVICES_FLUSH = "pinot.tables.devices.flush-threshold-time";
    private static final String DEVICES_PERCENT = "pinot.tables.devices.compaction.invalid-records-threshold-percent";

    @Test
    void devicesThresholdKeepsTodaysPercentWithoutTheProperty() throws IOException {
        JsonNode task = read("table-config-devices.json", new MockEnvironment())
                .path("task").path("taskTypeConfigsMap").path(COMPACTION);

        assertThat(task.path("invalidRecordsThresholdPercent").asString()).isEqualTo("30");
        assertThat(task.path("invalidRecordsThresholdCount").asString()).isEqualTo("1");
        assertThat(task.path("schedule").asString()).isEqualTo("0 0 3 * * ?");
    }

    @Test
    void devicesCompactionThresholdIsOne() throws IOException {
        JsonNode table = read("table-config-devices.json", new MockEnvironment().withProperty(DEVICES_PERCENT, "0"));
        JsonNode task = table.path("task").path("taskTypeConfigsMap").path(COMPACTION);

        assertThat(task.path("invalidRecordsThresholdCount").asString()).isEqualTo("1");
        assertThat(task.path("invalidRecordsThresholdPercent").asString()).isEqualTo("0");
        assertThat(task.path("schedule").asString()).isEqualTo("0 0 3 * * ?");
        assertThat(task.path("bufferTimePeriod").asString()).isEqualTo("4h");
        assertReplicaConsensusWithoutCap(task);
        assertThat(table.path("upsertConfig").has("deleteRecordColumn")).isFalse();
        assertThat(table.path("upsertConfig").path("snapshot").asString()).isEqualTo("ENABLE");
    }

    // Devices take few rows a day: a 24h flush (inside the 72h topic retention) and an hourly merge of the closed
    // segments keep the table to a few segments instead of hundreds of 2-row ones that every server start must load.
    // The flush is a property, so an env opts in; the merge task itself is switched in PinotConfigInitializer.
    @Test
    void devicesFlushKeepsTodaysSixHoursWithoutTheProperty() throws IOException {
        JsonNode table = read("table-config-devices.json", new MockEnvironment());

        assertThat(flushTime(table)).isEqualTo("6h");
    }

    @Test
    void devicesMergesSmallSegments() throws IOException {
        JsonNode table = read("table-config-devices.json", new MockEnvironment().withProperty(DEVICES_FLUSH, "24h"));
        JsonNode merge = table.path("task").path("taskTypeConfigsMap").path("UpsertCompactMergeTask");

        assertThat(flushTime(table)).isEqualTo("24h");
        assertThat(merge.path("schedule").asString()).isEqualTo("0 30 * * * ?");
        assertThat(merge.path("bufferTimePeriod").asString()).isEqualTo("1d");
        assertThat(merge.path("maxNumSegmentsPerTask").asString()).isEqualTo("50");
        assertThat(merge.path("validDocIdsConsensusMode").asString()).isEqualTo("EQUAL");
        assertThat(table.path("upsertConfig").path("snapshot").asString()).isEqualTo("ENABLE");
        assertThat(table.path("upsertConfig").has("metadataTTL")).isFalse();
    }

    private static String flushTime(JsonNode table) {
        return table.path("tableIndexConfig").path("streamConfigs").path("realtime.segment.flush.threshold.time").asString();
    }

    @Test
    void logsHasUnscheduledInMemoryCompaction() throws IOException {
        JsonNode table = read("table-config-logs-realtime.json", new MockEnvironment());
        JsonNode task = table.path("task").path("taskTypeConfigsMap").path(COMPACTION);

        assertThat(task.isObject()).isTrue();
        assertThat(task.has("schedule")).isFalse();
        assertThat(task.path("validDocIdsType").asString()).isEqualTo("IN_MEMORY");
        assertThat(task.path("invalidRecordsThresholdCount").asString()).isEqualTo("1");
        assertThat(task.path("invalidRecordsThresholdPercent").asString()).isEqualTo("0");
        assertThat(task.path("bufferTimePeriod").asString()).isEqualTo("4h");
        assertReplicaConsensusWithoutCap(task);
        assertThat(table.path("upsertConfig").has("deleteRecordColumn")).isFalse();
        assertThat(table.path("upsertConfig").has("snapshot")).isFalse();
    }

    @Test
    void auditEventsKeepsLongDetailsWithoutADictionary() throws IOException {
        JsonNode table = read("table-config-audit-events-realtime.json", new MockEnvironment());
        List<String> withoutDictionary = table.path("tableIndexConfig").path("noDictionaryColumns").valueStream()
                .map(JsonNode::asString)
                .toList();

        assertThat(withoutDictionary).contains("details", "changes");
    }

    private static void assertReplicaConsensusWithoutCap(JsonNode task) {
        assertThat(task.has("tableMaxNumTasks")).isFalse();
        assertThat(task.path("validDocIdsConsensusMode").asString()).isEqualTo("EQUAL");
        assertThat(task.path("validDocIdsValidationMode").asString()).isEqualTo("STRICT");
    }

    // Placeholders resolved the way PinotConfigInitializer does it, against the environment.
    private static JsonNode read(String file, MockEnvironment environment) throws IOException {
        try (InputStream in = new ClassPathResource("pinot/config/" + file).getInputStream()) {
            return JSON.readTree(environment.resolvePlaceholders(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
        }
    }
}
