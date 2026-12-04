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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class MachineRepositoryWindowsByOrganizationIT extends BaseMongoIntegrationTest {

    private static final String NORTHWIND = "org-northwind";
    private static final String HARBOR = "org-harbor";
    private static final String ACME = "org-acme";

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MachineRepository repository;

    @BeforeEach
    void setUp() {
        mongoTemplate.dropCollection(Machine.class);
    }

    @Test
    void findByStatusInAndOsTypeAndOrganizationIdIn_returnsConnectedWindowsMachinesOfTheOrganizations() {
        // setup
        save("m-1", NORTHWIND, OsType.WINDOWS, DeviceStatus.MANAGED);
        save("m-2", HARBOR, OsType.WINDOWS, DeviceStatus.OFFLINE);
        save("m-3", NORTHWIND, OsType.MAC_OS, DeviceStatus.MANAGED);
        save("m-4", NORTHWIND, OsType.WINDOWS, DeviceStatus.ARCHIVED);
        save("m-5", ACME, OsType.WINDOWS, DeviceStatus.MANAGED);
        save("m-6", NORTHWIND, OsType.WINDOWS, DeviceStatus.PENDING);

        // execution
        List<MachineOrganizationView> machines = repository.findByStatusInAndOsTypeAndOrganizationIdIn(
                DeviceStatus.CONNECTED, OsType.WINDOWS, List.of(NORTHWIND, HARBOR));

        // verifications
        assertThat(machines)
                .extracting(MachineOrganizationView::getMachineId, MachineOrganizationView::getOrganizationId)
                .containsExactlyInAnyOrder(tuple("m-1", NORTHWIND), tuple("m-2", HARBOR));
    }

    private void save(String machineId, String organizationId, OsType osType, DeviceStatus status) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setTenantId("tenant-1");
        machine.setOrganizationId(organizationId);
        machine.setOsType(osType);
        machine.setStatus(status);
        mongoTemplate.save(machine);
    }
}
