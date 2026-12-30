package com.openframe.data.repository.rmm;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.openframe.data.document.rmm.script.ExecutionStatus;
import com.openframe.data.document.rmm.script.ScriptExecution;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class CustomScheduleScriptExecutionRepositoryImplRespondedIT {

    private static final String TENANT_ID = "tenant-1";
    private static final String EXECUTION_ID = "exec-1";

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7"));

    private static MongoClient client;
    private static MongoTemplate mongoTemplate;
    private static CustomScheduleScriptExecutionRepositoryImpl repo;

    @BeforeAll
    static void connect() {
        client = MongoClients.create(MONGO.getConnectionString());
        mongoTemplate = new MongoTemplate(client, "responded");
        repo = new CustomScheduleScriptExecutionRepositoryImpl(mongoTemplate);
    }

    @AfterAll
    static void disconnect() {
        client.close();
    }

    @BeforeEach
    void clean() {
        mongoTemplate.dropCollection(ScriptExecution.class);
    }

    @Test
    void countResponded_queuedAndRunningDevicesHaveNotResponded() {
        save("m-queued", ExecutionStatus.QUEUED);
        save("m-running", ExecutionStatus.RUNNING);
        save("m-success", ExecutionStatus.SUCCESS);
        save("m-script-error", ExecutionStatus.SCRIPT_ERROR);
        save("m-failed", ExecutionStatus.FAILED);
        save("m-cancelled", ExecutionStatus.CANCELLED);

        Map<String, Long> responded = repo.countRespondedDevicesByExecutionIds(TENANT_ID, List.of(EXECUTION_ID));

        assertThat(responded).containsExactly(Map.entry(EXECUTION_ID, 4L));
    }

    @Test
    void countResponded_onlyQueuedDevices_noneResponded() {
        save("m-1", ExecutionStatus.QUEUED);
        save("m-2", ExecutionStatus.QUEUED);

        Map<String, Long> responded = repo.countRespondedDevicesByExecutionIds(TENANT_ID, List.of(EXECUTION_ID));

        assertThat(responded).isEmpty();
    }

    private static void save(String machineId, ExecutionStatus status) {
        mongoTemplate.save(ScriptExecution.builder()
                .tenantId(TENANT_ID)
                .executionId(EXECUTION_ID)
                .machineId(machineId)
                .status(status)
                .build());
    }
}
