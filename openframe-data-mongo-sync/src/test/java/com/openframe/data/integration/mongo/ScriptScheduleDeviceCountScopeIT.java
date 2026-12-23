package com.openframe.data.integration.mongo;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.mongo.CustomerScopeProvider;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.rmm.CustomScriptScheduleRepositoryImpl;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.core.convert.DefaultDbRefResolver;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Script schedules sorted by device count: the count comes from a {@code $lookup} on the assignments, which carry
 * no customer. A caller limited to A must not have B's devices counted (they would also show in the cursor).
 */
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class ScriptScheduleDeviceCountScopeIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "tenant-1";
    private static final AtomicReference<Optional<Set<String>>> RESTRICTION = new AtomicReference<>(Optional.empty());

    private static MongoClient client;
    private static MongoTemplate raw;
    private static CustomScriptScheduleRepositoryImpl repository;

    @BeforeAll
    static void connect() {
        client = MongoClients.create(mongoUri());
        SimpleMongoClientDatabaseFactory factory = new SimpleMongoClientDatabaseFactory(client, "schedule-count-scope");
        MongoCustomConversions conversions = new MongoCustomConversions(List.of());
        MongoMappingContext context = new MongoMappingContext();
        context.setSimpleTypeHolder(conversions.getSimpleTypeHolder());
        context.setInitialEntitySet(Set.of(ScheduleScript.class, Machine.class));
        context.afterPropertiesSet();
        MappingMongoConverter converter = new MappingMongoConverter(new DefaultDbRefResolver(factory), context);
        converter.setCustomConversions(conversions);
        converter.afterPropertiesSet();
        raw = new MongoTemplate(factory, converter);
        TenantAwareMongoTemplate template = new TenantAwareMongoTemplate(factory, converter, () -> TENANT);
        template.setCustomerScopeProvider(() -> new CustomerScopeProvider() {
            @Override
            public Optional<Set<String>> restriction() {
                return RESTRICTION.get();
            }

            @Override
            public RuntimeException outsideScope(String collection) {
                return new IllegalStateException("outside scope: " + collection);
            }
        });
        repository = new CustomScriptScheduleRepositoryImpl(template);
    }

    @AfterAll
    static void disconnect() {
        client.close();
    }

    @BeforeEach
    void seed() {
        RESTRICTION.set(Optional.empty());
        for (String collection : List.of("script_schedules", "script_schedules_machines_assigned", "machines")) {
            raw.remove(new Query(), collection);
        }
        machine("a1", "org-a");
        machine("a2", "org-a");
        machine("b1", "org-b");
        machine("b2", "org-b");
        schedule("s-many-b", "a1", "b1", "b2");
        schedule("s-two-a", "a1", "a2");
    }

    @Test
    @DisplayName("Given s-many-b (A1, B1, B2) and s-two-a (A1, A2), then by device count descending an admin sees s-many-b first and tech-a sees s-two-a first")
    void deviceCountSort_countsOnlyDevicesTheCallerCanSee() {
        assertThat(page()).containsExactly("s-many-b", "s-two-a");

        RESTRICTION.set(Optional.of(Set.of("org-a")));
        assertThat(page()).containsExactly("s-two-a", "s-many-b");
    }

    private List<String> page() {
        return repository.findPageForTenant(TENANT, null, null, "deviceCount", Sort.Direction.DESC, null, false, 10)
                .stream().map(ScheduleScript::getId).toList();
    }

    private static void machine(String machineId, String organizationId) {
        raw.insert(new Document("tenantId", TENANT).append("machineId", machineId).append("organizationId", organizationId),
                "machines");
    }

    private static void schedule(String id, String... machineIds) {
        raw.insert(new Document("_id", id).append("tenantId", TENANT).append("name", id)
                .append("deviceCriteria", new Document("organizationIds", List.of("org-a"))), "script_schedules");
        for (String machineId : machineIds) {
            raw.insert(new Document("tenantId", TENANT).append("scriptScheduleId", id).append("machineId", machineId),
                    "script_schedules_machines_assigned");
        }
    }
}
