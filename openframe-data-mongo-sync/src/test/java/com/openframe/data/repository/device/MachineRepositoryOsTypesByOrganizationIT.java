package com.openframe.data.repository.device;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import com.openframe.data.repository.device.model.MachineIdView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class MachineRepositoryOsTypesByOrganizationIT extends BaseMongoIntegrationTest {

    private static final String NORTHWIND = "win-org-it-northwind";
    private static final String HARBOR = "win-org-it-harbor";
    private static final String ACME = "win-org-it-acme";
    private static final String TENANT_ID = "tenant-win-org-it";

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MachineRepository repository;

    @BeforeEach
    void setUp() {
        mongoTemplate.remove(Query.query(Criteria.where("tenantId").is(TENANT_ID)), Machine.class);
    }

    @Test
    void findByStatusInAndOsTypeInAndOrganizationIdIn_returnsMachinesOfTheOrganizationsInTheStatuses() {
        // setup
        save("win-org-it-m-1", NORTHWIND, OsType.WINDOWS, DeviceStatus.MANAGED);
        save("win-org-it-m-2", HARBOR, OsType.WINDOWS, DeviceStatus.OFFLINE);
        save("win-org-it-m-3", NORTHWIND, OsType.MAC_OS, DeviceStatus.MANAGED);
        save("win-org-it-m-4", NORTHWIND, OsType.WINDOWS, DeviceStatus.ARCHIVED);
        save("win-org-it-m-5", ACME, OsType.WINDOWS, DeviceStatus.MANAGED);
        save("win-org-it-m-6", NORTHWIND, OsType.WINDOWS, DeviceStatus.PENDING);
        save("win-org-it-m-7", NORTHWIND, null, DeviceStatus.MANAGED);

        // execution
        List<MachineIdView> machines = repository.findByStatusInAndOsTypeInAndOrganizationIdIn(
                DeviceStatus.CONNECTED, List.of(OsType.WINDOWS, OsType.MAC_OS), List.of(NORTHWIND, HARBOR));

        // verifications
        assertThat(machines)
                .extracting(MachineIdView::getMachineId)
                .containsExactlyInAnyOrder("win-org-it-m-1", "win-org-it-m-2", "win-org-it-m-3");
    }

    private void save(String machineId, String organizationId, OsType osType, DeviceStatus status) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setTenantId(TENANT_ID);
        machine.setOrganizationId(organizationId);
        machine.setOsType(osType);
        machine.setStatus(status);
        mongoTemplate.save(machine);
    }
}
