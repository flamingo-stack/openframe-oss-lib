package com.openframe.data.integration.repository.rmm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.RunningExecutionRows;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.RmmIntegrationTestApplication;
import com.openframe.data.repository.device.MachineOrganizationLookup;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The customer stamp on script executions (RBAC decision 4) against a real Mongo: each row gets the customer its
 * device belongs to at dispatch, and a device that moves later leaves its earlier rows with the old customer.
 */
@SpringBootTest(classes = RmmIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class ScriptExecutionOrganizationStampIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "tenant-a";
    private static final String OTHER_TENANT = "tenant-b";

    @Autowired
    private ScriptExecutionRepository repository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void reset() {
        mongoTemplate.remove(new Query(), ScriptExecution.class);
        mongoTemplate.remove(new Query(), Machine.class);
    }

    @Test
    @DisplayName("saveRunning stamps each row with its device's current customer; an unknown device or one without a customer gets none")
    void saveRunning_stampsTheCustomerOfEachDevice() {
        machine(TENANT, "m-1", "org-a");
        machine(TENANT, "m-2", "org-b");
        machine(TENANT, "m-none", null);

        List<ScriptExecution> rows = repository.saveRunning(rows("exec-1", "m-1", "m-2", "m-none", "m-unknown"));

        assertThat(rows).extracting(ScriptExecution::getMachineId, ScriptExecution::getOrganizationId)
                .containsExactly(tuple("m-1", "org-a"), tuple("m-2", "org-b"), tuple("m-none", null),
                        tuple("m-unknown", null));
        assertThat(mongoTemplate.findAll(ScriptExecution.class))
                .extracting(ScriptExecution::getMachineId, ScriptExecution::getOrganizationId)
                .contains(tuple("m-1", "org-a"), tuple("m-2", "org-b"));
    }

    @Test
    @DisplayName("a device that moves to another customer keeps its earlier rows with the old customer; new rows get the new one")
    void deviceMoves_earlierRowsKeepTheOldCustomer() {
        machine(TENANT, "m-1", "org-a");
        repository.saveQueued(rows("exec-before", "m-1"));

        moveMachine("m-1", "org-b");
        repository.saveQueued(rows("exec-after", "m-1"));

        assertThat(mongoTemplate.findAll(ScriptExecution.class))
                .extracting(ScriptExecution::getExecutionId, ScriptExecution::getOrganizationId)
                .containsExactlyInAnyOrder(tuple("exec-before", "org-a"), tuple("exec-after", "org-b"));
    }

    @Test
    @DisplayName("the lookup reads only the given tenant's devices")
    void lookup_isScopedToTheTenant() {
        machine(OTHER_TENANT, "m-1", "org-of-another-tenant");

        assertThat(MachineOrganizationLookup.currentOrganizations(mongoTemplate, TENANT, List.of("m-1"))).isEmpty();
        assertThat(MachineOrganizationLookup.currentOrganizations(mongoTemplate, OTHER_TENANT, List.of("m-1")))
                .containsEntry("m-1", "org-of-another-tenant");
    }

    private void machine(String tenantId, String machineId, String organizationId) {
        Machine machine = new Machine();
        machine.setTenantId(tenantId);
        machine.setMachineId(machineId);
        machine.setOrganizationId(organizationId);
        mongoTemplate.insert(machine);
    }

    private void moveMachine(String machineId, String organizationId) {
        Query machine = new Query(Criteria.where("machineId").is(machineId));
        mongoTemplate.updateFirst(machine, new Update().set("organizationId", organizationId), Machine.class);
    }

    private static RunningExecutionRows rows(String executionId, String... machineIds) {
        return RunningExecutionRows.builder()
                .tenantId(TENANT)
                .executionId(executionId)
                .scriptId("script-1")
                .machineIds(List.of(machineIds))
                .build();
    }
}
