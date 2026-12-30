package com.openframe.data.integration.repository.device.mdm;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.openframe.data.document.device.mdm.FleetHostDeletion;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.repository.device.mdm.FleetHostDeletionRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class FleetHostDeletionRepositoryIT extends BaseMongoIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final Instant AT = Instant.parse("2026-12-15T10:00:00Z");
    private static final Instant NOW = AT.plus(Duration.ofHours(1));

    private static MongoClient client;
    private static MongoTemplate template;
    private static FleetHostDeletionRepository repository;

    @BeforeAll
    static void setUp() {
        String uri = System.getProperty("mongo.external.uri");
        if (uri == null) {
            if (!MONGO.isRunning()) {
                MONGO.start();
            }
            uri = MONGO.getConnectionString() + "/?directConnection=true";
        }
        client = MongoClients.create(uri);
        template = new MongoTemplate(client, "test");
        repository = new FleetHostDeletionRepository(template);
    }

    @AfterAll
    static void tearDown() {
        client.close();
    }

    @BeforeEach
    void resetCollection() {
        template.remove(new Query(), FleetHostDeletion.class);
    }

    @Test
    void request_twice_keepsTheFirstRequestTimeAndAttemptsAndTakesTheNewHost() {
        // setup
        repository.request(TENANT_A, "m-1", "enrollment-1", 1L, AT);
        repository.retryAt(single(), NOW);

        // execution
        repository.request(TENANT_A, "m-1", "enrollment-2", 2L, AT.plusSeconds(600));

        // verifications
        FleetHostDeletion deletion = single();
        assertThat(deletion.getId()).isEqualTo(FleetHostDeletion.idOf(TENANT_A, "m-1"));
        assertThat(deletion.getRequestedAt()).isEqualTo(AT);
        assertThat(deletion.getAttempts()).isEqualTo(1);
        assertThat(deletion.getEnrollmentId()).isEqualTo("enrollment-2");
        assertThat(deletion.getFleetHostId()).isEqualTo(2L);
    }

    @Test
    void findDue_givesOnlyTheTenantsRequestsPastTheDelayAndTheirNextAttempt_oldestFirst() {
        // setup
        repository.request(TENANT_A, "due-later-request", "e", 1L, AT.plusSeconds(60));
        repository.request(TENANT_A, "due-first-request", "e", 2L, AT);
        repository.request(TENANT_A, "too-recent", "e", 3L, NOW);
        repository.request(TENANT_A, "waiting", "e", 4L, AT);
        repository.waitUntil(find("waiting"), NOW.plusSeconds(1));
        repository.request(TENANT_A, "retry-due", "e", 5L, AT.plusSeconds(120));
        repository.retryAt(find("retry-due"), NOW);
        repository.request(TENANT_B, "other-tenant", "e", 6L, AT);

        // execution
        List<FleetHostDeletion> due = repository.findDue(TENANT_A, NOW.minusSeconds(60), NOW, 10);

        // verifications
        assertThat(due).extracting(FleetHostDeletion::getMachineId)
                .containsExactly("due-first-request", "due-later-request", "retry-due");
        assertThat(repository.findDue(TENANT_A, NOW.minusSeconds(60), NOW, 1)).hasSize(1);
    }

    @Test
    void waitUntil_setsTheNextAttemptWithoutCountingAnAttempt() {
        // setup
        repository.request(TENANT_A, "m-1", "e", 1L, AT);

        // execution
        repository.waitUntil(single(), NOW);

        // verifications
        assertThat(single().getAttempts()).isZero();
        assertThat(single().getNextAttemptAt()).isEqualTo(NOW);
    }

    @Test
    void remove_onlyTheRequestForThatHost() {
        // setup
        repository.request(TENANT_A, "m-1", "e", 1L, AT);
        FleetHostDeletion seen = single();
        repository.request(TENANT_A, "m-1", "e", 2L, AT);

        // execution
        repository.remove(seen);

        // verifications
        assertThat(single().getFleetHostId()).isEqualTo(2L);

        // execution
        repository.remove(single());

        // verifications
        assertThat(template.count(new Query(), FleetHostDeletion.class)).isZero();
    }

    private static FleetHostDeletion single() {
        List<FleetHostDeletion> all = template.findAll(FleetHostDeletion.class);
        assertThat(all).hasSize(1);
        return all.getFirst();
    }

    private static FleetHostDeletion find(String machineId) {
        return template.findById(FleetHostDeletion.idOf(TENANT_A, machineId), FleetHostDeletion.class);
    }
}
