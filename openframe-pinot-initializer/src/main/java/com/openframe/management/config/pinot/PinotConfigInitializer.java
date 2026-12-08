package com.openframe.management.config.pinot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import tools.jackson.databind.json.JsonMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Slf4j
@Configuration
public class PinotConfigInitializer {

    private final ResourceLoader resourceLoader;
    private final Environment environment;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final List<PinotConfig> tables;

    @Value("${pinot.controller.url}")
    private String pinotControllerUrl;

    @Value("${pinot.config.enabled:true}")
    private boolean pinotConfigEnabled;

    @Value("${pinot.config.retry.max-attempts:5}")
    private int maxRetries;

    @Value("${pinot.config.retry.delay-ms:5000}")
    private long retryDelayMs;

    // Off: every start reloads, as before. On: only when the columns or the reload hash changed.
    @Value("${pinot.config.reload-on-change.enabled:false}")
    private boolean reloadOnChange;

    // Off: UpsertCompactMergeTask is dropped from the table config before the deploy, so the controller stops it.
    @Value("${pinot.tables.devices.compact-merge.enabled:false}")
    private boolean compactMergeEnabled;

    static final String RELOAD_HASH_KEY = "openframe.reloadHash";
    private static final String HASH_ALGORITHM = "SHA-256";
    private static final String TABLE_INDEX_CONFIG = "tableIndexConfig";
    private static final String STREAM_CONFIGS = "streamConfigs";
    private static final String FIELD_CONFIG_LIST = "fieldConfigList";
    private static final String INGESTION_CONFIG = "ingestionConfig";
    private static final String TRANSFORM_CONFIGS = "transformConfigs";
    private static final String METADATA = "metadata";
    private static final String CUSTOM_CONFIGS = "customConfigs";
    private static final String TASK = "task";
    private static final String TASK_TYPE_CONFIGS_MAP = "taskTypeConfigsMap";
    private static final String COMPACT_MERGE_TASK = "UpsertCompactMergeTask";

    private static final List<String> FIELD_SPECS =
            List.of("dimensionFieldSpecs", "metricFieldSpecs", "dateTimeFieldSpecs", "complexFieldSpecs");

    // Two constructors and none marked: Spring would look for a no-arg one and fail.
    @Autowired
    public PinotConfigInitializer(ResourceLoader resourceLoader, Environment environment,
                                  List<PinotConfig> tables) {
        this(resourceLoader, environment, tables, new RestTemplate());
    }

    PinotConfigInitializer(ResourceLoader resourceLoader, Environment environment,
                           List<PinotConfig> tables, RestTemplate restTemplate) {
        this.resourceLoader = resourceLoader;
        this.environment = environment;
        this.tables = tables;
        this.restTemplate = restTemplate;
        this.objectMapper = new JsonMapper();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void init() {
        if (!pinotConfigEnabled) {
            log.info("Pinot configuration deployment is disabled");
            return;
        }

        log.info("Starting Pinot configuration deployment to {}", pinotControllerUrl);

        List<String> failed = new ArrayList<>();
        for (PinotConfig config : tables) {
            try {
                deployPinotConfig(config);
            } catch (Exception e) {
                log.error("Failed to deploy Pinot configuration for {}", config.getName(), e);
                failed.add(config.getName());
            }
        }

        if (failed.isEmpty()) {
            log.info("Pinot configuration deployment completed successfully");
        } else {
            log.error("Pinot configuration deployment FAILED for {} of {} table(s): {}. "
                    + "Affected tables may be missing, stale, or rejected by the controller. "
                    + "See preceding stack traces for the underlying cause.",
                    failed.size(), tables.size(), failed);
        }
    }

    private void deployPinotConfig(PinotConfig config) {
        log.info("Deploying Pinot configuration for: {}", config.getName());

        try {
            String schemaConfig = resolvePlaceholders(loadResource(config.getSchemaFile()));
            String resolvedRealtimeConfig = resolvePlaceholders(loadResource(config.getTableRealtimeConfigFile()));
            String realtimeTableConfig = withEnabledTasks(resolvedRealtimeConfig);

            AtomicBoolean schemaChanged = new AtomicBoolean();
            deployWithRetry(() -> schemaChanged.set(columnsChange(schemaConfig)), "schema comparison for " + config.getName());
            String reloadHash = reloadHash(realtimeTableConfig);
            AtomicBoolean indexesChanged = new AtomicBoolean();
            deployWithRetry(() -> indexesChanged.set(indexesChange(realtimeTableConfig, reloadHash)),
                    "index comparison for " + config.getName());
            boolean columnsChanged = schemaChanged.get();
            boolean indexHashChanged = indexesChanged.get();
            boolean reload = needsReload(columnsChanged, indexHashChanged);
            String stampedTableConfig = withReloadHash(realtimeTableConfig, reloadHash);
            deployWithRetry(() -> deploySchema(schemaConfig), "schema for " + config.getName());
            String firstTableConfig = configBeforeReload(reload, realtimeTableConfig, stampedTableConfig);
            deployWithRetry(() -> deployTableConfig(firstTableConfig, config.getName()), "realtime table config for " + config.getName());


            if (config.getTableOfflineConfigFile() != null) {
                String offlineTableConfig = resolvePlaceholders(loadResource(config.getTableOfflineConfigFile()));
                deployWithRetry(() -> deployTableConfig(offlineTableConfig, config.getName()), "offline table config for " + config.getName());

            }

            if (reload) {
                deployWithRetry(() -> reloadSegments(realtimeTableConfig), "segment reload for " + config.getName());
                deployWithRetry(() -> deployTableConfig(stampedTableConfig, config.getName()),
                        "realtime table config hash for " + config.getName());
            } else {
                log.info("Pinot table {}: columns and indexes unchanged, no segment reload", config.getName());
            }
            if (schemaChanged.get()) {
                forceCommitConsumingSegments(realtimeTableConfig);
            }

            log.info("Successfully deployed Pinot configuration for: {}", config.getName());

        } catch (Exception e) {
            log.error("Failed to load Pinot configuration files for {}", config.getName(), e);
            throw new RuntimeException("Failed to load Pinot configuration for " + config.getName(), e);
        }
    }

    private String loadResource(String resourcePath) throws IOException {
        Resource resource = resourceLoader.getResource("classpath:pinot/config/" + resourcePath);
        if (!resource.exists()) {
            throw new IOException("Resource not found: " + resourcePath);
        }
        try (var inputStream = resource.getInputStream()) {
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String resolvePlaceholders(String config) {
        return environment.resolveRequiredPlaceholders(config);
    }

    private void deployWithRetry(Runnable deployment, String configType) {
        int retryCount = 0;
        Exception lastException = null;

        while (retryCount < maxRetries) {
            try {
                deployment.run();
                return;
            } catch (ResourceAccessException e) {
                lastException = e;
                retryCount++;

                if (retryCount >= maxRetries) {
                    log.error("Failed to deploy {} after {} retries", configType, maxRetries, e);
                    throw new RuntimeException("Failed to deploy " + configType + " after " + maxRetries + " retries", e);
                }

                log.warn("Failed to deploy {}, retrying in {} ms (attempt {}/{})",
                        configType, retryDelayMs, retryCount, maxRetries);

                try {
                    TimeUnit.MILLISECONDS.sleep(retryDelayMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("Interrupted while waiting to retry deployment", ie);
                }
            } catch (Exception e) {
                log.error("Non-retryable error deploying {}", configType, e);
                throw new RuntimeException("Failed to deploy " + configType, e);
            }
        }

        if (lastException != null) {
            throw new RuntimeException("Failed to deploy " + configType + " after " + maxRetries + " retries", lastException);
        }
    }

    private void deploySchema(String schemaConfig) {
        String url = String.format("http://%s/schemas", pinotControllerUrl);

        try {
            objectMapper.readTree(schemaConfig);
            HttpHeaders headers = createHeaders();
            HttpEntity<String> request = new HttpEntity<>(schemaConfig, headers);
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.POST, request, String.class);

            if (response.getStatusCode() == HttpStatus.OK) {
                log.info("Successfully deployed schema configuration");
            } else {
                log.error("Failed to deploy schema configuration. Status: {}", response.getStatusCode());
                throw new RuntimeException("Failed to deploy schema configuration. Status: " + response.getStatusCode());
            }

        } catch (Exception e) {
            log.error("Error deploying schema configuration", e);
            throw new RuntimeException("Failed to deploy schema configuration", e);
        }
    }

    private void deployTableConfig(String tableConfig, String configName) {
        try {
            String tableName = resolveTableNameWithType(tableConfig);

            String updateUrl = String.format("http://%s/tables/%s", pinotControllerUrl, tableName);
            String createUrl = String.format("http://%s/tables", pinotControllerUrl);

            HttpHeaders headers = createHeaders();
            HttpEntity<String> request = new HttpEntity<>(tableConfig, headers);

            try {
                ResponseEntity<String> response = restTemplate.exchange(updateUrl, HttpMethod.PUT, request, String.class);

                if (response.getStatusCode() == HttpStatus.OK) {
                    log.info("Successfully updated table configuration for {} ({})", tableName, configName);
                } else {
                    log.error("Failed to update table configuration for {}. Status: {}", tableName, response.getStatusCode());
                    throw new RuntimeException("Failed to update table configuration. Status: " + response.getStatusCode());
                }

            } catch (HttpClientErrorException.NotFound e) {
                ResponseEntity<String> response = restTemplate.exchange(createUrl, HttpMethod.POST, request, String.class);

                if (response.getStatusCode() == HttpStatus.OK) {
                    log.info("Successfully created table configuration for {} ({})", tableName, configName);
                } else {
                    log.error("Failed to create table configuration for {}. Status: {}", tableName, response.getStatusCode());
                    throw new RuntimeException("Failed to create table configuration. Status: " + response.getStatusCode());
                }
            }

        } catch (Exception e) {
            log.error("Error deploying table configuration for {}", configName, e);
            throw new RuntimeException("Failed to deploy table configuration for " + configName, e);
        }
    }

    // A reload rebuilds every segment of the table on the shared servers and commits the consuming ones, so it runs only
    // when what a segment is built with changed: the indexes and ingestion transforms, hashed here, or the columns.
    // streamConfigs (flush thresholds, topic) and the rest of the table config apply without one.
    String reloadHash(String tableConfig) {
        try {
            JsonNode table = objectMapper.readTree(tableConfig);
            ObjectNode indexed = objectMapper.createObjectNode();
            JsonNode indexConfig = table.path(TABLE_INDEX_CONFIG);
            if (indexConfig instanceof ObjectNode indexConfigObject) {
                ObjectNode indexesOnly = indexConfigObject.deepCopy();
                indexesOnly.remove(STREAM_CONFIGS);
                indexed.set(TABLE_INDEX_CONFIG, indexesOnly);
            }
            JsonNode fieldConfigs = table.path(FIELD_CONFIG_LIST);
            JsonNode transforms = table.path(INGESTION_CONFIG).path(TRANSFORM_CONFIGS);
            indexed.set(FIELD_CONFIG_LIST, fieldConfigs);
            indexed.set(TRANSFORM_CONFIGS, transforms);
            String canonical = objectMapper.writeValueAsString(indexed);
            byte[] bytes = canonical.getBytes(StandardCharsets.UTF_8);
            byte[] digest = MessageDigest.getInstance(HASH_ALGORITHM).digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (JacksonException | NoSuchAlgorithmException e) {
            throw new RuntimeException("Failed to hash Pinot table configuration", e);
        }
    }

    private boolean needsReload(boolean schemaChanged, boolean indexesChanged) {
        return !reloadOnChange || schemaChanged || indexesChanged;
    }

    private String withEnabledTasks(String tableConfig) {
        if (compactMergeEnabled) {
            return tableConfig;
        }
        try {
            JsonNode table = objectMapper.readTree(tableConfig);
            JsonNode tasks = table.path(TASK).path(TASK_TYPE_CONFIGS_MAP);
            if (!(tasks instanceof ObjectNode taskMap) || !taskMap.has(COMPACT_MERGE_TASK)) {
                return tableConfig;
            }
            taskMap.remove(COMPACT_MERGE_TASK);
            return objectMapper.writeValueAsString(table);
        } catch (JacksonException e) {
            throw new RuntimeException("Failed to read Pinot table configuration", e);
        }
    }

    // Before a reload the config goes without the hash, so a reload that fails is retried at the next start.
    private static String configBeforeReload(boolean reload, String unstamped, String stamped) {
        return reload ? unstamped : stamped;
    }

    private String withReloadHash(String tableConfig, String reloadHash) {
        try {
            ObjectNode table = (ObjectNode) objectMapper.readTree(tableConfig);
            ObjectNode customConfigs = table.withObjectProperty(METADATA).withObjectProperty(CUSTOM_CONFIGS);
            customConfigs.put(RELOAD_HASH_KEY, reloadHash);
            return objectMapper.writeValueAsString(table);
        } catch (JacksonException e) {
            throw new RuntimeException("Failed to read Pinot table configuration", e);
        }
    }

    // Whether the stored table was built with other indexes than the ones about to be deployed. A table the controller
    // does not have yet is no change: it has no segments. A stored table without the hash (deployed before it existed)
    // or one that cannot be read counts as a change, so it is reloaded once, as every boot did before.
    private boolean indexesChange(String tableConfig, String reloadHash) {
        try {
            JsonNode desired = objectMapper.readTree(tableConfig);
            String tableName = desired.get("tableName").asString();
            String tableType = desired.get("tableType").asString();
            String typeParam = tableType.toLowerCase();
            String url = String.format("http://%s/tables/%s?type=%s", pinotControllerUrl, tableName, typeParam);
            HttpEntity<String> request = new HttpEntity<>(createHeaders());
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.GET, request, String.class);
            String body = response.getBody();
            String storedType = tableType.toUpperCase();
            JsonNode storedTable = objectMapper.readTree(body).path(storedType);
            JsonNode customConfigs = storedTable.path(METADATA).path(CUSTOM_CONFIGS);
            String stored = customConfigs.path(RELOAD_HASH_KEY).asString("");
            boolean changed = !reloadHash.equals(stored);
            String verdict = changed ? "changed" : "unchanged";
            log.info("Pinot table {}: indexes {}", tableName, verdict);
            return changed;
        } catch (HttpClientErrorException.NotFound e) {
            return false;
        } catch (ResourceAccessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Could not compare the Pinot table config with the stored one, treating it as changed", e);
            return true;
        }
    }

    // A column added to the schema only materialises in already-persisted segments when they are
    // reloaded; without this, queries selecting the new column see it missing on historical data.
    private void reloadSegments(String tableConfig) {
        String tableName = resolveTableNameWithType(tableConfig);
        try {
            String url = String.format("http://%s/segments/%s/reload", pinotControllerUrl, tableName);

            HttpHeaders headers = createHeaders();
            HttpEntity<String> request = new HttpEntity<>(null, headers);
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.POST, request, String.class);

            if (response.getStatusCode() == HttpStatus.OK) {
                log.info("Triggered segment reload for {}: {}", tableName, response.getBody());
            } else {
                log.error("Failed to trigger segment reload for {}. Status: {}", tableName, response.getStatusCode());
                throw new RuntimeException("Failed to trigger segment reload. Status: " + response.getStatusCode());
            }

        } catch (HttpClientErrorException.NotFound e) {
            log.info("No segments in {} yet, nothing to reload", tableName);
        } catch (Exception e) {
            log.error("Error triggering segment reload", e);
            throw new RuntimeException("Failed to trigger segment reload", e);
        }
    }

    // Whether the schema about to be posted adds, drops or retypes a column of the one the controller holds. A schema
    // the controller does not have yet is no change: no consuming segment was built on an older one. When the stored
    // schema cannot be read or compared, it counts as a change, so the consuming segment is committed anyway.
    private boolean columnsChange(String schemaConfig) {
        try {
            JsonNode desired = objectMapper.readTree(schemaConfig);
            String schemaName = desired.get("schemaName").asString();
            String url = String.format("http://%s/schemas/%s", pinotControllerUrl, schemaName);
            ResponseEntity<String> response =
                    restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(createHeaders()), String.class);
            JsonNode stored = objectMapper.readTree(response.getBody());
            boolean changed = !columns(stored).equals(columns(desired));
            log.info("Pinot schema {}: columns {}", schemaName, changed ? "changed" : "unchanged");
            return changed;
        } catch (HttpClientErrorException.NotFound e) {
            return false;
        } catch (ResourceAccessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Could not compare the Pinot schema with the stored one, treating it as changed", e);
            return true;
        }
    }

    private static Map<String, String> columns(JsonNode schema) {
        Map<String, String> columns = new TreeMap<>();
        for (String specs : FIELD_SPECS) {
            for (JsonNode field : schema.path(specs).values()) {
                String arity = field.path("singleValueField").asBoolean(true) ? "" : "[]";
                columns.put(field.path("name").asString(), field.path("dataType").asString() + arity);
            }
        }
        return columns;
    }

    // A REALTIME table's consuming segment keeps the columns it started with; the segment reload only reaches
    // completed segments. Committing the consuming segments now starts new ones on the new schema, so values written
    // to the new columns from here on are not lost until the machine is written again. Best effort: a failure here
    // leaves the table as it was before this fix and must not fail the deployment.
    private void forceCommitConsumingSegments(String tableConfig) {
        try {
            JsonNode tableConfigJson = objectMapper.readTree(tableConfig);
            if (!"REALTIME".equalsIgnoreCase(tableConfigJson.get("tableType").asString())) {
                return;
            }
            String tableName = tableConfigJson.get("tableName").asString();
            String url = String.format("http://%s/tables/%s/forceCommit", pinotControllerUrl, tableName);
            ResponseEntity<String> response =
                    restTemplate.exchange(url, HttpMethod.POST, new HttpEntity<>(null, createHeaders()), String.class);
            if (response.getStatusCode().is2xxSuccessful()) {
                log.info("Forced commit of the consuming segments of {}: {}", tableName, response.getBody());
            } else {
                log.warn("Force commit of the consuming segments of {} answered {}", tableName, response.getStatusCode());
            }
        } catch (Exception e) {
            log.warn("Force commit of the consuming segments failed; new columns fill from the next segment", e);
        }
    }

    private String resolveTableNameWithType(String tableConfig) {
        try {
            JsonNode tableConfigJson = objectMapper.readTree(tableConfig);
            String baseTableName = tableConfigJson.get("tableName").asString();
            String tableType = tableConfigJson.get("tableType").asString();
            if ("REALTIME".equalsIgnoreCase(tableType)) {
                return baseTableName + "_REALTIME";
            }
            return baseTableName + "_OFFLINE";
        } catch (JacksonException e) {
            throw new RuntimeException("Failed to read Pinot table configuration", e);
        }
    }

    private HttpHeaders createHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        return headers;
    }
}
