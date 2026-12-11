package com.openframe.data.repository.device;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import com.openframe.data.repository.device.model.MachineOrganizationView;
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
import static org.assertj.core.api.Assertions.tuple;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class MachineRepositoryWindowsByOrganizationIT extends BaseMongoIntegrationTest {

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
    void findByStatusInAndOsTypeAndOrganizationIdIn_returnsWindowsMachinesOfTheOrganizationsInTheStatuses() {
        // setup
        save("win-org-it-m-1", NORTHWIND, OsType.WINDOWS, DeviceStatus.MANAGED);
        save("win-org-it-m-2", HARBOR, OsType.WINDOWS, DeviceStatus.OFFLINE);
        save("win-org-it-m-3", NORTHWIND, OsType.MAC_OS, DeviceStatus.MANAGED);
        save("win-org-it-m-4", NORTHWIND, OsType.WINDOWS, DeviceStatus.ARCHIVED);
        save("win-org-it-m-5", ACME, OsType.WINDOWS, DeviceStatus.MANAGED);
        save("win-org-it-m-6", NORTHWIND, OsType.WINDOWS, DeviceStatus.PENDING);

        // execution
        List<MachineOrganizationView> machines = repository.findByStatusInAndOsTypeAndOrganizationIdIn(
                DeviceStatus.CONNECTED, OsType.WINDOWS, List.of(NORTHWIND, HARBOR));

        // verifications
        assertThat(machines)
                .extracting(MachineOrganizationView::getMachineId, MachineOrganizationView::getOrganizationId,
                        MachineOrganizationView::getStatus)
                .containsExactlyInAnyOrder(tuple("win-org-it-m-1", NORTHWIND, DeviceStatus.MANAGED),
                        tuple("win-org-it-m-2", HARBOR, DeviceStatus.OFFLINE));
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
