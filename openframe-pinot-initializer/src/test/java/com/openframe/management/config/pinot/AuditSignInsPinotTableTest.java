package com.openframe.management.config.pinot;

import com.openframe.data.document.audit.AuditAction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class AuditSignInsPinotTableTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CONFIG_DIR = "pinot/config/";
    private static final String AUDIT_SCHEMA = "schema-audit-events.json";
    private static final String AUDIT_TABLE = "table-config-audit-events-realtime.json";
    private static final String SIGN_INS_SCHEMA = "schema-audit-sign-ins.json";
    private static final String SIGN_INS_TABLE = "table-config-audit-sign-ins-realtime.json";
    private static final String RETENTION_DAYS = "pinot.tables.audit-sign-ins.retention-days";
    private static final String TOPIC = "devshared.audit.events";
    private static final String FLUSH_TIME = "realtime.segment.flush.threshold.time";
    private static final String FILTER_THAT_DROPS_EVERYTHING_ELSE = "or(isNull(action), not(regexpLike(action, "
            + "'^(auth[.]login|auth[.]login[.]fail|auth[.]logout|auth[.]session[.]renew)$')))";
    private static final Pattern KEPT_ACTIONS = Pattern.compile("regexpLike\\(action, '([^']+)'\\)");

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(OssPinotTables.class);

    @Test
    void schema_ofTheSignIns_sameColumnsAsTheAuditEvents() throws IOException {
        // setup
        ObjectNode auditSchema = read(AUDIT_SCHEMA, environment());

        // execution
        ObjectNode signInsSchema = read(SIGN_INS_SCHEMA, environment());

        // verifications
        assertThat(signInsSchema.path("schemaName").asString()).isEqualTo("dev_audit_sign_ins");
        assertThat(signInsSchema.without("schemaName").toString())
                .isEqualTo(auditSchema.without("schemaName").toString());
    }

    @Test
    void table_ofTheSignIns_differsFromTheAuditEventsOnlyInNameRetentionFilterAndFlushTime() throws IOException {
        // setup
        ObjectNode auditTable = read(AUDIT_TABLE, environment());
        ObjectNode signInsTable = read(SIGN_INS_TABLE, environment());

        // execution
        String restOfTheAuditTable = withoutNameRetentionFilterAndFlushTime(auditTable);
        String restOfTheSignInsTable = withoutNameRetentionFilterAndFlushTime(signInsTable);

        // verifications
        assertThat(restOfTheSignInsTable).isEqualTo(restOfTheAuditTable);
    }

    @Test
    void table_ofTheSignIns_readsTheAuditTopicAndKeepsAYearByDefault() throws IOException {
        // setup
        MockEnvironment withoutRetention = environment();

        // execution
        JsonNode table = read(SIGN_INS_TABLE, withoutRetention);

        // verifications
        JsonNode segments = table.path("segmentsConfig");
        JsonNode stream = table.path("tableIndexConfig").path("streamConfigs");
        assertThat(table.path("tableName").asString()).isEqualTo("dev_audit_sign_ins");
        assertThat(segments.path("retentionTimeUnit").asString()).isEqualTo("DAYS");
        assertThat(segments.path("retentionTimeValue").asString()).isEqualTo("365");
        assertThat(stream.path("stream.kafka.topic.name").asString()).isEqualTo(TOPIC);
    }

    @Test
    void table_ofTheSignIns_closesOneSegmentADay() throws IOException {
        // setup
        MockEnvironment environment = environment();

        // execution
        JsonNode table = read(SIGN_INS_TABLE, environment);

        // verifications
        JsonNode stream = table.path("tableIndexConfig").path("streamConfigs");
        assertThat(stream.path(FLUSH_TIME).asString()).isEqualTo("24h");
    }

    @Test
    void table_retentionSet_keepsThatManyDays() throws IOException {
        // setup
        MockEnvironment halfAYear = environment().withProperty(RETENTION_DAYS, "180");

        // execution
        JsonNode table = read(SIGN_INS_TABLE, halfAYear);

        // verifications
        assertThat(table.path("segmentsConfig").path("retentionTimeValue").asString()).isEqualTo("180");
    }

    @Test
    void filter_ofTheSignIns_theFormProvenOnPinot() throws IOException {
        // setup
        MockEnvironment environment = environment();

        // execution
        String filter = filterOf(read(SIGN_INS_TABLE, environment));

        // verifications
        assertThat(filter).isEqualTo(FILTER_THAT_DROPS_EVERYTHING_ELSE);
    }

    @Test
    void filter_everyActionOfTheCatalog_keepsExactlyTheSignIns() throws IOException {
        // setup
        String filter = filterOf(read(SIGN_INS_TABLE, environment()));
        Matcher kept = KEPT_ACTIONS.matcher(filter);
        assertThat(kept.find()).isTrue();
        Pattern keptActions = Pattern.compile(kept.group(1));

        // execution
        List<String> keptNames = Arrays.stream(AuditAction.values())
                .map(AuditAction::getName)
                .filter(name -> keptActions.matcher(name).find())
                .toList();

        // verifications
        assertThat(keptNames).isNotEmpty().containsExactlyInAnyOrderElementsOf(AuditAction.SIGN_IN_NAMES);
    }

    @ParameterizedTest
    @CsvSource({
            "true,  true,  true",
            "true,  false, false",
            "false, true,  false",
            "true,  '',    false",
            "'',    true,  false"
    })
    void context_auditAndSignInsSwitches_tableOnlyWithBothOn(String audit, String signIns, boolean expected) {
        // setup
        ApplicationContextRunner switched = contextRunner.withPropertyValues("openframe.audit.enabled=" + audit,
                "pinot.tables.audit-sign-ins.enabled=" + signIns);

        // execution
        switched.run(context -> {
            // verifications
            List<String> tables = context.getBeansOfType(PinotConfig.class).values().stream()
                    .map(PinotConfig::getName)
                    .toList();
            assertThat(tables.contains("audit_sign_ins")).isEqualTo(expected);
        });
    }

    @Test
    void context_signInsSwitchAbsent_noTable() {
        // setup
        ApplicationContextRunner auditOnly = contextRunner.withPropertyValues("openframe.audit.enabled=true");

        // execution
        auditOnly.run(context ->
                // verifications
                assertThat(context.getBeansOfType(PinotConfig.class).values())
                        .extracting(PinotConfig::getName)
                        .containsExactlyInAnyOrder("devices", "logs", "audit_events"));
    }

    private static String withoutNameRetentionFilterAndFlushTime(ObjectNode table) {
        table.remove("tableName");
        ((ObjectNode) table.path("segmentsConfig")).remove("retentionTimeValue");
        ((ObjectNode) table.path("ingestionConfig")).remove("filterConfig");
        ((ObjectNode) table.path("tableIndexConfig").path("streamConfigs")).remove(FLUSH_TIME);
        return table.toString();
    }

    private static String filterOf(JsonNode table) {
        return table.path("ingestionConfig").path("filterConfig").path("filterFunction").asString();
    }

    private static MockEnvironment environment() {
        return new MockEnvironment()
                .withProperty("pinot.tables.audit-events.name", "dev_audit_events")
                .withProperty("pinot.tables.audit-events.topic", TOPIC)
                .withProperty("pinot.tables.audit-events.replication", "1")
                .withProperty("pinot.tables.audit-sign-ins.name", "dev_audit_sign_ins")
                .withProperty("spring.oss-tenant.kafka.bootstrap-servers", "kafka:9092");
    }

    private static ObjectNode read(String file, MockEnvironment environment) throws IOException {
        ClassPathResource resource = new ClassPathResource(CONFIG_DIR + file);
        String text = resource.getContentAsString(StandardCharsets.UTF_8);
        String resolved = environment.resolveRequiredPlaceholders(text);
        return (ObjectNode) JSON.readTree(resolved);
    }
}
