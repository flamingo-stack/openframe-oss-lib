package com.openframe.management.config.pinot;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class PinotConfigInitializerTest {

    private static final String CONTROLLER = "pinot-controller:9000";
    private static final String DEVICES_SCHEMA_URL = "http://" + CONTROLLER + "/schemas/devices";
    private static final String DEVICES_FORCE_COMMIT_URL = "http://" + CONTROLLER + "/tables/devices/forceCommit";
    private static final String LOGS_RELOAD_URL_PREFIX = "http://" + CONTROLLER + "/segments/logs";
    private static final String DEVICES_TABLE_URL = "http://" + CONTROLLER + "/tables/devices?type=realtime";
    private static final String DEVICES_UPDATE_URL = "http://" + CONTROLLER + "/tables/devices_REALTIME";
    private static final String DEVICES_RELOAD_URL = "http://" + CONTROLLER + "/segments/devices_REALTIME/reload";
    private static final String RELOAD_JOB_ID = "job-1";
    private static final String RELOAD_STATUS_URL = "http://" + CONTROLLER + "/segments/segmentReloadStatus/" + RELOAD_JOB_ID;
    private static final String RELOAD_DONE = """
            {"totalSegmentCount": 3, "successCount": 3, "failureCount": 0, "totalServerCallsFailed": 0}""";
    private static final String AUDIT_EVENTS_RELOAD_URL = "http://" + CONTROLLER + "/segments/audit_events_REALTIME/reload";
    private static final String COMPACT_MERGE_TASK = "UpsertCompactMergeTask";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}:]+)(:[^}]*)?}");
    private static final Map<String, String> TABLE_NAMES = Map.of(
            "pinot.tables.devices.name", "devices",
            "pinot.tables.logs.name", "logs",
            "pinot.tables.audit-events.name", "audit_events");

    @Mock
    private RestTemplate restTemplate;

    @Mock
    private Environment environment;

    private PinotConfigInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = initializerFor(ossTables());
        lenient().when(environment.resolveRequiredPlaceholders(anyString())).thenAnswer(invocation -> resolve(invocation.getArgument(0)));
        lenient().when(restTemplate.exchange(anyString(), any(HttpMethod.class), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{}"));
    }

    @Test
    void init_storedDevicesSchemaLacksAColumn_forceCommitsTheConsumingSegments() {
        // setup
        storedDevicesSchema("""
                {"schemaName": "devices", "dimensionFieldSpecs": [{"name": "machineId", "dataType": "STRING"}]}""");

        // execution
        initializer.init();

        // verifications
        verify(restTemplate).exchange(eq(DEVICES_FORCE_COMMIT_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void init_storedDevicesSchemaHasTheSameColumns_noForceCommit() {
        // setup
        storedDevicesSchema(resolve(resource("schema-devices.json")));

        // execution
        initializer.init();

        // verifications
        verify(restTemplate, never()).exchange(eq(DEVICES_FORCE_COMMIT_URL), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void init_devicesSchemaNewToTheController_noForceCommit() {
        // setup
        when(restTemplate.exchange(eq(DEVICES_SCHEMA_URL), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null));

        // execution
        initializer.init();

        // verifications
        verify(restTemplate, never()).exchange(eq(DEVICES_FORCE_COMMIT_URL), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void init_storedSchemaUnreadable_treatedAsChangedAndForceCommitted() {
        // setup
        when(restTemplate.exchange(eq(DEVICES_SCHEMA_URL), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "boom", null, null, null));

        // execution
        initializer.init();

        // verifications
        verify(restTemplate).exchange(eq(DEVICES_FORCE_COMMIT_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void init_forceCommitFails_startupContinuesWithTheNextTable() {
        // setup
        storedDevicesSchema("""
                {"schemaName": "devices", "dimensionFieldSpecs": [{"name": "machineId", "dataType": "STRING"}]}""");
        when(restTemplate.exchange(eq(DEVICES_FORCE_COMMIT_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "boom", null, null, null));

        // execution
        assertThatCode(() -> initializer.init()).doesNotThrowAnyException();

        // verifications
        verify(restTemplate).exchange(startsWith(LOGS_RELOAD_URL_PREFIX), eq(HttpMethod.POST),
                any(HttpEntity.class), eq(String.class));
    }

    @Test
    void init_onlyDevicesRegistered_leavesOtherTablesUntouched() {
        // setup
        OssPinotTables ossPinotTables = new OssPinotTables();
        PinotConfig devices = ossPinotTables.devicesPinotTable();
        List<PinotConfig> onlyDevices = List.of(devices);
        PinotConfigInitializer devicesOnly = initializerFor(onlyDevices);

        // execution
        devicesOnly.init();

        // verifications
        verify(restTemplate).exchange(eq(DEVICES_SCHEMA_URL), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class));
        verify(restTemplate, never()).exchange(startsWith(LOGS_RELOAD_URL_PREFIX), any(HttpMethod.class),
                any(HttpEntity.class), eq(String.class));
    }

    @Test
    void init_forceCommitAnswersAccepted_loggedAsForced(CapturedOutput output) {
        // setup
        storedDevicesSchema("""
                {"schemaName": "devices", "dimensionFieldSpecs": [{"name": "machineId", "dataType": "STRING"}]}""");
        when(restTemplate.exchange(eq(DEVICES_FORCE_COMMIT_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.accepted().body("{\"forceCommitStatus\": \"SUCCESS\"}"));

        // execution
        initializer.init();

        // verifications
        assertThat(output).contains("Forced commit of the consuming segments of devices")
                .doesNotContain("Force commit of the consuming segments of devices answered");
    }

    @Test
    void init_newTableWithNoSegmentsYet_deploymentCompletes(CapturedOutput output) {
        PinotConfigInitializer auditOnly = initializerFor(List.of(new OssPinotTables().auditEventsPinotTable()));
        when(restTemplate.exchange(eq(AUDIT_EVENTS_RELOAD_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null,
                        "{\"code\":404,\"error\":\"Failed to find any segments in table: audit_events_REALTIME on every instance\"}"
                                .getBytes(), null));

        auditOnly.init();

        assertThat(output).contains("Pinot configuration deployment completed successfully")
                .doesNotContain("Pinot configuration deployment FAILED");
    }

    @Test
    void init_storedDevicesTableHasTheSameIndexes_noReload() {
        // setup
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {\"metadata\": {\"customConfigs\": {\"" + PinotConfigInitializer.RELOAD_HASH_KEY
                + "\": \"" + devicesHash() + "\"}}}}");

        // execution
        initializer.init();

        // verifications
        verify(restTemplate, never()).exchange(eq(DEVICES_RELOAD_URL), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
        assertThat(devicesTableBodies()).singleElement().asString().contains(devicesHash());
    }

    @Test
    void init_storedDevicesTableWithoutTheHash_reloadsThenStampsIt() {
        // setup
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {\"metadata\": {\"customConfigs\": {}}}}");
        devicesReloadJob(RELOAD_DONE);

        // execution
        initializer.init();

        // verifications
        verify(restTemplate).exchange(eq(DEVICES_RELOAD_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class));
        List<String> bodies = devicesTableBodies();
        assertThat(bodies).hasSize(2);
        assertThat(bodies.get(0)).doesNotContain(PinotConfigInitializer.RELOAD_HASH_KEY);
        assertThat(bodies.get(1)).contains(devicesHash());
    }

    @Test
    void init_storedDevicesSchemaLacksAColumn_reloadsEvenWithTheSameIndexes() {
        // setup
        storedDevicesSchema("""
                {"schemaName": "devices", "dimensionFieldSpecs": [{"name": "machineId", "dataType": "STRING"}]}""");
        storedDevicesTable("{\"REALTIME\": {\"metadata\": {\"customConfigs\": {\"" + PinotConfigInitializer.RELOAD_HASH_KEY
                + "\": \"" + devicesHash() + "\"}}}}");

        // execution
        initializer.init();

        // verifications
        verify(restTemplate).exchange(eq(DEVICES_RELOAD_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void init_devicesTableNewToTheController_noReloadAndStamped() {
        // setup
        when(restTemplate.exchange(eq(DEVICES_SCHEMA_URL), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null));
        when(restTemplate.exchange(eq(DEVICES_TABLE_URL), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null));

        // execution
        initializer.init();

        // verifications
        verify(restTemplate, never()).exchange(eq(DEVICES_RELOAD_URL), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
        assertThat(devicesTableBodies()).singleElement().asString().contains(devicesHash());
    }

    @Test
    void init_storedDevicesTableUnreadable_reloadsAsIfChanged() {
        // setup
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("not json");

        // execution
        initializer.init();

        // verifications
        verify(restTemplate).exchange(eq(DEVICES_RELOAD_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void init_reloadJobPollsUntilDone_thenStampsTheHash() {
        // setup
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {}}");
        devicesReloadJob("""
                {"totalSegmentCount": 3, "successCount": 1, "failureCount": 0, "totalServerCallsFailed": 0}""", RELOAD_DONE);

        // execution
        initializer.init();

        // verifications
        verify(restTemplate, times(2)).exchange(eq(RELOAD_STATUS_URL), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class));
        assertThat(devicesTableBodies()).last().asString().contains(devicesHash());
    }

    @Test
    void init_reloadFinished_stampsOnlyTheHashIntoTheControllersCurrentConfig() {
        // setup
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("""
                {"REALTIME": {"tableName": "devices_REALTIME", "tableType": "REALTIME", "deployedByANewerStart": true}}""");
        devicesReloadJob(RELOAD_DONE);

        // execution
        initializer.init();

        // verifications
        String stamped = devicesTableBodies().getLast();
        assertThat(stamped).contains(devicesHash()).contains("deployedByANewerStart").doesNotContain("streamConfigs");
    }

    @Test
    void init_reloadOnChangeOn_waitsOffTheStartupThread() {
        // setup
        List<Runnable> waits = new ArrayList<>();
        ReflectionTestUtils.setField(initializer, "reloadWaiter", (Executor) waits::add);
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {}}");
        devicesReloadJob(RELOAD_DONE);

        // execution
        initializer.init();
        boolean stampedBeforeTheWait = devicesTableBodies().stream().anyMatch(body -> body.contains(PinotConfigInitializer.RELOAD_HASH_KEY));
        waits.forEach(Runnable::run);

        // verifications
        assertThat(stampedBeforeTheWait).isFalse();
        assertThat(waits).isNotEmpty();
        assertThat(devicesTableBodies()).last().asString().contains(devicesHash());
    }

    @Test
    void init_reloadJobReportsFailedSegments_hashNotStamped() {
        // setup
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {}}");
        devicesReloadJob("""
                {"totalSegmentCount": 3, "successCount": 2, "failureCount": 1, "totalServerCallsFailed": 0}""");

        // execution
        initializer.init();

        // verifications
        assertThat(devicesTableBodies()).noneMatch(body -> body.contains(PinotConfigInitializer.RELOAD_HASH_KEY));
    }

    @Test
    void init_reloadJobStillRunningAtTheTimeout_hashNotStamped() {
        // setup
        ReflectionTestUtils.setField(initializer, "reloadWaitTimeoutMs", 0L);
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {}}");
        devicesReloadJob("""
                {"totalSegmentCount": 3, "successCount": 1, "failureCount": 0, "totalServerCallsFailed": 0}""");

        // execution
        initializer.init();

        // verifications
        assertThat(devicesTableBodies()).noneMatch(body -> body.contains(PinotConfigInitializer.RELOAD_HASH_KEY));
    }

    @Test
    void init_devicesTableHasNoSegments_stampsWithoutWaiting() {
        // setup
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {}}");
        when(restTemplate.exchange(eq(DEVICES_RELOAD_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null));

        // execution
        initializer.init();

        // verifications
        verify(restTemplate, never()).exchange(startsWith(RELOAD_STATUS_URL), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
        assertThat(devicesTableBodies()).last().asString().contains(devicesHash());
    }

    @Test
    void init_reloadStatusUnreachable_hashNotStampedAndDeploySucceeds(CapturedOutput output) {
        // setup
        ReflectionTestUtils.setField(initializer, "reloadWaitTimeoutMs", 0L);
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {}}");
        devicesReloadTriggered();
        when(restTemplate.exchange(eq(RELOAD_STATUS_URL), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "boom", null, null, null));

        // execution
        initializer.init();

        // verifications
        assertThat(devicesTableBodies()).noneMatch(body -> body.contains(PinotConfigInitializer.RELOAD_HASH_KEY));
        assertThat(output.getOut()).doesNotContain("Pinot configuration deployment FAILED");
    }

    @Test
    void init_reloadAnswerWithoutAJobId_hashNotStamped() {
        // setup
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {}}");

        // execution
        initializer.init();

        // verifications
        verify(restTemplate).exchange(eq(DEVICES_RELOAD_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class));
        assertThat(devicesTableBodies()).noneMatch(body -> body.contains(PinotConfigInitializer.RELOAD_HASH_KEY));
    }

    @Test
    void init_reloadFails_hashNotStampedSoTheNextStartRetries() {
        // setup
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {}}");
        when(restTemplate.exchange(eq(DEVICES_RELOAD_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "boom", null, null, null));

        // execution
        initializer.init();

        // verifications
        assertThat(devicesTableBodies()).noneMatch(body -> body.contains(PinotConfigInitializer.RELOAD_HASH_KEY));
    }

    @Test
    void init_reloadOnChangeOff_reloadsEvenWithTheSameIndexes() {
        // setup
        ReflectionTestUtils.setField(initializer, "reloadOnChange", false);
        storedDevicesSchema(resolve(resource("schema-devices.json")));
        storedDevicesTable("{\"REALTIME\": {\"metadata\": {\"customConfigs\": {\"" + PinotConfigInitializer.RELOAD_HASH_KEY
                + "\": \"" + devicesHash() + "\"}}}}");

        // execution
        initializer.init();

        // verifications
        verify(restTemplate).exchange(eq(DEVICES_RELOAD_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class));
        verify(restTemplate, never()).exchange(startsWith(RELOAD_STATUS_URL), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
        assertThat(devicesTableBodies()).last().asString().contains(devicesHash());
    }

    @Test
    void init_compactMergeOff_devicesTableGoesWithoutTheMergeTask() {
        // execution
        initializer.init();

        // verifications
        assertThat(devicesTableBodies()).isNotEmpty()
                .noneMatch(body -> body.contains(COMPACT_MERGE_TASK))
                .allMatch(body -> body.contains("UpsertCompactionTask"));
    }

    @Test
    void init_compactMergeOn_devicesTableKeepsTheMergeTask() {
        // setup
        ReflectionTestUtils.setField(initializer, "compactMergeEnabled", true);

        // execution
        initializer.init();

        // verifications
        assertThat(devicesTableBodies()).isNotEmpty().allMatch(body -> body.contains(COMPACT_MERGE_TASK));
    }

    @Test
    void reloadHash_ignoresStreamConfigsButNotIndexes() {
        // setup
        String devices = resolve(resource("table-config-devices.json"));
        String otherFlush = devices.replaceFirst("\"realtime.segment.flush.threshold.time\": \"[^\"]*\"",
                "\"realtime.segment.flush.threshold.time\": \"48h\"");
        String otherIndex = devices.replace("\"rangeIndexColumns\": [", "\"rangeIndexColumns\": [\"osType\", ");

        // verifications
        assertThat(otherFlush).isNotEqualTo(devices);
        assertThat(otherIndex).isNotEqualTo(devices);
        assertThat(initializer.reloadHash(otherFlush)).isEqualTo(devicesHash());
        assertThat(initializer.reloadHash(otherIndex)).isNotEqualTo(devicesHash());
    }

    private PinotConfigInitializer initializerFor(List<PinotConfig> tables) {
        DefaultResourceLoader resourceLoader = new DefaultResourceLoader();
        PinotConfigInitializer created = new PinotConfigInitializer(resourceLoader, environment, tables, restTemplate);
        ReflectionTestUtils.setField(created, "pinotControllerUrl", CONTROLLER);
        ReflectionTestUtils.setField(created, "pinotConfigEnabled", true);
        ReflectionTestUtils.setField(created, "maxRetries", 1);
        ReflectionTestUtils.setField(created, "retryDelayMs", 0L);
        ReflectionTestUtils.setField(created, "reloadOnChange", true);
        ReflectionTestUtils.setField(created, "reloadWaitTimeoutMs", 60_000L);
        ReflectionTestUtils.setField(created, "reloadPollMs", 0L);
        ReflectionTestUtils.setField(created, "reloadWaiter", (Executor) Runnable::run);
        return created;
    }

    private static List<PinotConfig> ossTables() {
        OssPinotTables ossPinotTables = new OssPinotTables();
        PinotConfig devices = ossPinotTables.devicesPinotTable();
        PinotConfig logs = ossPinotTables.logsPinotTable();
        return List.of(devices, logs);
    }

    private void devicesReloadTriggered() {
        String triggered = "{\"status\": \"{\\\"devices_REALTIME\\\": {\\\"numMessagesSent\\\": \\\"1\\\", "
                + "\\\"reloadJobId\\\": \\\"" + RELOAD_JOB_ID + "\\\"}}\"}";
        when(restTemplate.exchange(eq(DEVICES_RELOAD_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(triggered));
    }

    @SuppressWarnings("unchecked")
    private void devicesReloadJob(String status, String... laterStatuses) {
        devicesReloadTriggered();
        ResponseEntity<String>[] later = Arrays.stream(laterStatuses).map(ResponseEntity::ok).toArray(ResponseEntity[]::new);
        when(restTemplate.exchange(eq(RELOAD_STATUS_URL), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(status), later);
    }

    private void storedDevicesTable(String body) {
        when(restTemplate.exchange(eq(DEVICES_TABLE_URL), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(body));
    }

    private String devicesHash() {
        return initializer.reloadHash(resolve(resource("table-config-devices.json")));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private List<String> devicesTableBodies() {
        ArgumentCaptor<HttpEntity> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate, atLeast(0))
                .exchange(eq(DEVICES_UPDATE_URL), eq(HttpMethod.PUT), captor.capture(), eq(String.class));
        return captor.getAllValues().stream().map(entity -> (String) entity.getBody()).toList();
    }

    private void storedDevicesSchema(String body) {
        when(restTemplate.exchange(eq(DEVICES_SCHEMA_URL), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(body));
    }

    private static String resource(String name) {
        try (var in = new DefaultResourceLoader().getResource("classpath:pinot/config/" + name).getInputStream()) {
            return new String(in.readAllBytes());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String resolve(String config) {
        Matcher matcher = PLACEHOLDER.matcher(config);
        StringBuilder resolved = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(resolved, TABLE_NAMES.getOrDefault(matcher.group(1), "1"));
        }
        matcher.appendTail(resolved);
        return resolved.toString();
    }
}
