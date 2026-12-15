package com.openframe.data.repository.device;

import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.MachineIntegrationTestApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MachineIntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class MachineRepositoryMdmManagedCountIT extends BaseMongoIntegrationTest {

    private static final String TENANT_ID = "tenant-mdm-managed-count-it";

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private MachineRepository repository;

    @BeforeEach
    void setUp() {
        mongoTemplate.remove(Query.query(Criteria.where("tenantId").is(TENANT_ID)), Machine.class);
    }

    @Test
    void countByStatusInAndOsTypeAndMdmEnrollmentState_countsConnectedWindowsPcsInTheEnrollmentState() {
        // setup
        save("mdm-count-it-1", OsType.WINDOWS, DeviceStatus.MANAGED, DeviceMdmEnrollmentState.MANAGED);
        save("mdm-count-it-2", OsType.WINDOWS, DeviceStatus.OFFLINE, DeviceMdmEnrollmentState.MANAGED);
        save("mdm-count-it-3", OsType.WINDOWS, DeviceStatus.MANAGED, DeviceMdmEnrollmentState.PENDING);
        save("mdm-count-it-4", OsType.WINDOWS, DeviceStatus.WIPED, DeviceMdmEnrollmentState.MANAGED);
        save("mdm-count-it-5", OsType.WINDOWS, DeviceStatus.ARCHIVED, DeviceMdmEnrollmentState.MANAGED);
        save("mdm-count-it-6", OsType.MAC_OS, DeviceStatus.MANAGED, DeviceMdmEnrollmentState.MANAGED);
        save("mdm-count-it-7", OsType.WINDOWS, DeviceStatus.MANAGED, null);

        // execution
        long count = repository.countByStatusInAndOsTypeAndMdmEnrollmentState(DeviceStatus.CONNECTED, OsType.WINDOWS,
                DeviceMdmEnrollmentState.MANAGED);

        // verifications
        assertThat(count).isEqualTo(2);
    }

    private void save(String machineId, OsType osType, DeviceStatus status, DeviceMdmEnrollmentState enrollmentState) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setTenantId(TENANT_ID);
        machine.setOsType(osType);
        machine.setStatus(status);
        if (enrollmentState != null) {
            machine.setMdmEnrollment(DeviceMdmEnrollment.builder().state(enrollmentState).build());
        }
        mongoTemplate.save(machine);
    }
}
