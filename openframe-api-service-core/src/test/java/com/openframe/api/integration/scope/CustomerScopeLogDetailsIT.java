package com.openframe.api.integration.scope;

import com.openframe.api.dto.audit.LogDetails;
import com.openframe.api.integration.BaseMongoIntegrationTest;
import com.openframe.api.integration.support.CustomerScopeIntegrationTestApplication;
import com.openframe.api.security.AccessAuthentications;
import com.openframe.api.service.LokiLogDetailsService;
import com.openframe.data.loki.toolevent.LokiLogEvent;
import com.openframe.data.loki.toolevent.LokiLogEventRepository;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.BuiltInRole;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.Optional;

import static com.openframe.api.integration.support.CustomerScopeIntegrationTestApplication.TENANT_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

/**
 * Log events of customer A and customer B in one tenant: a person limited to A under
 * {@code openframe.access.mode=enforce} opens an A event in full and gets nothing for a B event, also when the
 * event names no customer and only its device tells; a person with every customer opens both, as today.
 */
@SpringBootTest(
        classes = CustomerScopeIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"openframe.tenant-isolation.enabled=true", "openframe.tool-events.store=loki"})
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class CustomerScopeLogDetailsIT extends BaseMongoIntegrationTest {

    private static final String ORG_A = "org-a";
    private static final String ORG_B = "org-b";
    private static final Instant AT = Instant.parse("2026-12-28T10:00:00Z");

    @Autowired
    private LokiLogDetailsService logDetailsService;

    @Autowired
    private LokiLogEventRepository lokiLogEventRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void seed() {
        SecurityContextHolder.clearContext();
        mongoTemplate.remove(new Query(), "machines");
        machine("device-a", ORG_A);
        machine("device-b", ORG_B);
        Mockito.reset(lokiLogEventRepository);
        event("event-a", ORG_A, "device-a");
        event("event-b", ORG_B, "device-b");
        event("event-b-device-only", null, "device-b");
        event("event-a-device-only", null, "device-a");
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Given A and B events, when the person limited to A opens them, then an A event answers in full and a B event answers nothing, by customer or by device")
    void limitedToA_opensOnlyAEvents() {
        SecurityContextHolder.getContext().setAuthentication(AccessAuthentications.enforce("u-tech-a", "technician",
                AccessLevels.highest(), AccessAuthentications.customers(ORG_A)));

        assertThat(open("event-a")).map(LogDetails::getOrganizationId).contains(ORG_A);
        assertThat(open("event-a-device-only")).map(LogDetails::getDeviceId).contains("device-a");
        assertThat(open("event-b")).isEmpty();
        assertThat(open("event-b-device-only")).isEmpty();
    }

    @Test
    @DisplayName("Given A and B events, when a person with every customer opens them, then both answer, as today")
    void everyCustomer_opensEveryEvent() {
        SecurityContextHolder.getContext().setAuthentication(AccessAuthentications.enforce("u-admin", BuiltInRole.ADMIN));

        assertThat(open("event-a")).isPresent();
        assertThat(open("event-b")).isPresent();
        assertThat(open("event-b-device-only")).isPresent();
    }

    private Optional<LogDetails> open(String toolEventId) {
        return logDetailsService.findLogDetails("2026-12-28", "MESHCENTRAL", "LOGIN", AT, toolEventId);
    }

    private void event(String toolEventId, String organizationId, String deviceId) {
        LokiLogEvent event = LokiLogEvent.builder().tenantId(TENANT_ID).toolType("MESHCENTRAL").eventType("LOGIN")
                .toolEventId(toolEventId).eventTimestamp(AT.toEpochMilli()).organizationId(organizationId)
                .deviceId(deviceId).message("signed in").build();
        Mockito.when(lokiLogEventRepository.find(anyString(), anyString(), any(), eq(toolEventId)))
                .thenReturn(Optional.of(event));
    }

    private void machine(String machineId, String organizationId) {
        mongoTemplate.insert(new Document("tenantId", TENANT_ID).append("machineId", machineId)
                .append("organizationId", organizationId), "machines");
    }
}
